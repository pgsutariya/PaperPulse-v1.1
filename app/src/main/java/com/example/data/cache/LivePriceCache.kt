package com.example.data.cache

import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import java.math.BigDecimal
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** Composite cache key strictly scoped to exchange + instrument token. */
data class ExchangeTokenKey(
    val exchange: String,
    val token: String
) {
    init {
        require(exchange.isNotBlank()) { "exchange must not be blank" }
        require(token.isNotBlank()) { "token must not be blank" }
    }

    override fun toString(): String = "$exchange:$token"

    companion object {
        fun of(exchange: String, token: String): ExchangeTokenKey =
            ExchangeTokenKey(
                exchange = exchange.trim().uppercase(Locale.US),
                token = token.trim()
            )

        /** Fallback key for non-Angel feeds that do not expose numeric broker tokens. */
        fun forSymbol(segment: MarketSegment, symbol: String): ExchangeTokenKey =
            ExchangeTokenKey(
                exchange = segment.name,
                token = "SYM:${symbol.trim().uppercase(Locale.US)}"
            )
    }
}

enum class PriceFreshness(val label: String) {
    LIVE("LIVE"),
    STALE("STALE"),
    CLOSED("CLOSED");

    val isActionable: Boolean get() = this == LIVE
}

data class CachedPriceEntry(
    val key: ExchangeTokenKey,
    val symbol: String,
    val ltp: BigDecimal,
    val exchangeTimestampMillis: Long,
    val receiveTimeMillis: Long,
    val previousClose: BigDecimal? = null,
    val dayHigh: BigDecimal? = null,
    val dayLow: BigDecimal? = null,
    val volume: Long? = null,
    val openInterest: Long? = null,
    val source: String = "",
    /** True for prices reloaded from Room after app restart; counts as STALE until a fresh tick arrives. */
    val isReloadedFromDisk: Boolean = false,
    val isSimulated: Boolean = false
)

sealed interface CacheUpdateResult {
    data class Accepted(val entry: CachedPriceEntry) : CacheUpdateResult
    data class IgnoredOutOfOrder(val incomingExchangeTs: Long, val cachedExchangeTs: Long) : CacheUpdateResult
    data class IgnoredInvalid(val reason: String) : CacheUpdateResult
}

/**
 * Process-wide, thread-safe in-memory live price cache shared by the engine, signal evaluator,
 * candle builder, and dashboard tabs. Keyed strictly by `(exchange, token)`.
 *
 * Guarantees:
 * - Concurrent safe atomic updates via [ConcurrentHashMap.compute].
 * - Rejects ticks older than the currently cached exchange timestamp.
 * - Tracks [isReloadedFromDisk] so prices restored after restart count as STALE until a fresh tick arrives.
 * - Evaluates staleness against configurable [staleAfterMillis] (default 5s during market hours).
 * - After market close, reports [PriceFreshness.CLOSED] so the last price stays visible labelled closed.
 */
@Singleton
class LivePriceCache @Inject constructor() {

    private val entriesByKey = ConcurrentHashMap<ExchangeTokenKey, CachedPriceEntry>()
    private val keyBySymbol = ConcurrentHashMap<String, ExchangeTokenKey>()
    private val ignoredOutOfOrder = AtomicLong(0L)
    private val acceptedCount = AtomicLong(0L)

    @Volatile
    var staleAfterMillis: Long = DEFAULT_STALE_AFTER_MS

    val outOfOrderIgnoredCount: Long get() = ignoredOutOfOrder.get()
    val totalAcceptedUpdates: Long get() = acceptedCount.get()

    /**
     * Inserts or updates a live tick. Atomically rejects invalid or older out-of-order ticks.
     */
    fun putTick(
        key: ExchangeTokenKey,
        symbol: String,
        ltp: BigDecimal,
        exchangeTimestampMillis: Long,
        receiveTimeMillis: Long = System.currentTimeMillis(),
        previousClose: BigDecimal? = null,
        dayHigh: BigDecimal? = null,
        dayLow: BigDecimal? = null,
        volume: Long? = null,
        openInterest: Long? = null,
        source: String = "",
        isSimulated: Boolean = false
    ): CacheUpdateResult {
        if (ltp <= BigDecimal.ZERO) {
            return CacheUpdateResult.IgnoredInvalid("non-positive LTP: $ltp")
        }
        if (exchangeTimestampMillis <= 0L) {
            return CacheUpdateResult.IgnoredInvalid("missing/non-positive exchange timestamp: $exchangeTimestampMillis")
        }

        val normalizedSymbol = symbol.trim().uppercase(Locale.US)
        var outcome: CacheUpdateResult = CacheUpdateResult.IgnoredInvalid("uninitialized")

        entriesByKey.compute(key) { _, prev ->
            if (prev != null && !prev.isReloadedFromDisk && exchangeTimestampMillis < prev.exchangeTimestampMillis) {
                ignoredOutOfOrder.incrementAndGet()
                outcome = CacheUpdateResult.IgnoredOutOfOrder(
                    incomingExchangeTs = exchangeTimestampMillis,
                    cachedExchangeTs = prev.exchangeTimestampMillis
                )
                return@compute prev
            }
            val next = CachedPriceEntry(
                key = key,
                symbol = normalizedSymbol.ifBlank { prev?.symbol.orEmpty() },
                ltp = ltp,
                exchangeTimestampMillis = exchangeTimestampMillis,
                receiveTimeMillis = receiveTimeMillis,
                previousClose = previousClose ?: prev?.previousClose,
                dayHigh = dayHigh ?: prev?.dayHigh,
                dayLow = dayLow ?: prev?.dayLow,
                volume = volume ?: prev?.volume,
                openInterest = openInterest ?: prev?.openInterest,
                source = source.ifBlank { prev?.source.orEmpty() },
                isReloadedFromDisk = false,
                isSimulated = isSimulated
            )
            acceptedCount.incrementAndGet()
            outcome = CacheUpdateResult.Accepted(next)
            next
        }

        if (outcome is CacheUpdateResult.Accepted && normalizedSymbol.isNotBlank()) {
            keyBySymbol[normalizedSymbol] = key
        }
        return outcome
    }

    /**
     * Loads a persisted last-known price after restart. Always marked [CachedPriceEntry.isReloadedFromDisk]
     * so it renders as STALE (or CLOSED after hours) and never arms/triggers/fills/exits until a fresh tick arrives.
     */
    fun seedReloadedFromDisk(
        key: ExchangeTokenKey,
        symbol: String,
        ltp: BigDecimal,
        lastKnownExchangeTs: Long = 0L,
        previousClose: BigDecimal? = null,
        dayHigh: BigDecimal? = null,
        dayLow: BigDecimal? = null,
        volume: Long? = null
    ) {
        if (ltp <= BigDecimal.ZERO) return
        val normalizedSymbol = symbol.trim().uppercase(Locale.US)
        entriesByKey.putIfAbsent(
            key,
            CachedPriceEntry(
                key = key,
                symbol = normalizedSymbol,
                ltp = ltp,
                exchangeTimestampMillis = lastKnownExchangeTs,
                receiveTimeMillis = 0L,
                previousClose = previousClose,
                dayHigh = dayHigh,
                dayLow = dayLow,
                volume = volume,
                source = "disk-reload",
                isReloadedFromDisk = true,
                isSimulated = false
            )
        )
        if (normalizedSymbol.isNotBlank()) {
            keyBySymbol.putIfAbsent(normalizedSymbol, key)
        }
    }

    fun get(exchange: String, token: String): CachedPriceEntry? =
        entriesByKey[ExchangeTokenKey.of(exchange, token)]

    fun get(key: ExchangeTokenKey): CachedPriceEntry? = entriesByKey[key]

    fun getBySymbol(symbol: String): CachedPriceEntry? {
        val key = keyBySymbol[symbol.trim().uppercase(Locale.US)] ?: return null
        return entriesByKey[key]
    }

    fun snapshot(): Map<ExchangeTokenKey, CachedPriceEntry> = HashMap(entriesByKey)

    fun freshnessOf(
        entry: CachedPriceEntry?,
        segment: MarketSegment,
        nowMillis: Long = System.currentTimeMillis(),
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isSimulatedSegment: Boolean = false
    ): PriceFreshness {
        if (!isSimulatedSegment && !MarketClock.isExchangeOpenForSignals(segment, nowMillis, instrumentType)) {
            return PriceFreshness.CLOSED
        }
        if (entry == null) return PriceFreshness.STALE
        if (entry.isReloadedFromDisk) return PriceFreshness.STALE
        if (entry.receiveTimeMillis <= 0L || entry.exchangeTimestampMillis <= 0L) return PriceFreshness.STALE

        val receiveAge = (nowMillis - entry.receiveTimeMillis).coerceAtLeast(0L)
        val exchangeAge = (nowMillis - entry.exchangeTimestampMillis).coerceAtLeast(0L)
        val limit = staleAfterMillis.coerceAtLeast(500L)
        return if (receiveAge > limit || exchangeAge > limit) {
            PriceFreshness.STALE
        } else {
            PriceFreshness.LIVE
        }
    }

    fun freshnessForSymbol(
        symbol: String,
        segment: MarketSegment,
        nowMillis: Long = System.currentTimeMillis(),
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isSimulatedSegment: Boolean = false
    ): PriceFreshness = freshnessOf(
        entry = getBySymbol(symbol),
        segment = segment,
        nowMillis = nowMillis,
        instrumentType = instrumentType,
        isSimulatedSegment = isSimulatedSegment
    )

    fun isPriceActionable(
        symbol: String,
        segment: MarketSegment,
        nowMillis: Long = System.currentTimeMillis(),
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isSimulatedSegment: Boolean = false
    ): Boolean = freshnessForSymbol(
        symbol = symbol,
        segment = segment,
        nowMillis = nowMillis,
        instrumentType = instrumentType,
        isSimulatedSegment = isSimulatedSegment
    ).isActionable

    fun clear() {
        entriesByKey.clear()
        keyBySymbol.clear()
        ignoredOutOfOrder.set(0L)
        acceptedCount.set(0L)
    }

    companion object {
        const val DEFAULT_STALE_AFTER_MS = 5_000L
    }
}
