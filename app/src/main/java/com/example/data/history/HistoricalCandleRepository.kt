package com.example.data.history

import com.example.data.feed.live.LiveFeedFactory
import com.example.domain.analysis.CandleResampler
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real exchange history so indicators and signals are computed on market data rather than the
 * synthetic warm-up bars:
 *  - CRYPTO: Binance public klines (no key needed), including taker-buy volume → true delta.
 *  - NSE / BSE / MCX: Angel One SmartAPI getCandleData (needs Angel One credentials in Feed Settings).
 * Timeframes the exchange does not serve directly (10m/45m/75m/125m/4H/1W/1Mo/3Mo) are resampled from a finer series.
 */
@Singleton
class HistoricalCandleRepository @Inject constructor(
    okHttpClient: OkHttpClient,
    private val feedFactory: LiveFeedFactory
) {
    private val http: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build()

    /**
     * [background] marks work nobody is looking at yet (the startup backfill). Angel One allows 40
     * candle requests a minute, and background requests leave some of those for charts the user opens.
     */
    suspend fun fetch(
        instrument: Instrument,
        tf: Timeframe,
        nowMillis: Long = System.currentTimeMillis(),
        background: Boolean = false
    ): Result<List<Candle>> {
        return when (instrument.segment) {
            MarketSegment.CRYPTO -> fetchBinance(instrument, tf)
            MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX -> fetchAngel(instrument, tf, nowMillis, background)
            MarketSegment.US_STOCK, MarketSegment.FOREX ->
                Result.failure(UnsupportedOperationException("Historical bars for ${instrument.segment.label} use live/delayed feed aggregation"))
        }
    }

    // ------------------------------------------------------------------ Binance

    private fun binanceSymbol(instrument: Instrument): String? {
        if (instrument.type == InstrumentType.OPTIONS) return null
        val raw = instrument.symbol.uppercase().removeSuffix("-PERP")
        return raw.takeIf { BINANCE_SYMBOL.matches(it) }
    }

    private suspend fun fetchBinance(instrument: Instrument, tf: Timeframe): Result<List<Candle>> {
        val symbol = binanceSymbol(instrument)
            ?: return Result.failure(IllegalArgumentException("${instrument.symbol} has no Binance spot history"))
        val (interval, resampleTo) = when (tf) {
            Timeframe.S1 -> "1s" to null
            Timeframe.S5 -> "1s" to Timeframe.S5
            Timeframe.S15 -> "1s" to Timeframe.S15
            Timeframe.S30 -> "1s" to Timeframe.S30
            Timeframe.M1 -> "1m" to null
            Timeframe.M3 -> "3m" to null
            Timeframe.M5 -> "5m" to null
            Timeframe.M10 -> "5m" to Timeframe.M10
            Timeframe.M15 -> "15m" to null
            Timeframe.M30 -> "30m" to null
            Timeframe.M45 -> "15m" to Timeframe.M45
            Timeframe.H1 -> "1h" to null
            Timeframe.M75 -> "15m" to Timeframe.M75
            Timeframe.M125 -> "5m" to Timeframe.M125
            Timeframe.H4 -> "4h" to null
            Timeframe.D1 -> "1d" to null
            Timeframe.W1 -> "1w" to null
            Timeframe.MN1 -> "1M" to null
            Timeframe.Q1 -> "1M" to Timeframe.Q1
        }
        val limit = if (resampleTo != null) 1000 else 600
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$BINANCE_BASE/api/v3/klines?symbol=$symbol&interval=$interval&limit=$limit")
                    .get()
                    .build()
                val base = http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Binance klines HTTP ${resp.code}")
                    parseBinanceKlines(resp.body?.string().orEmpty())
                }
                if (resampleTo != null) CandleResampler.resample(base, resampleTo, MarketSegment.CRYPTO) else base
            }
        }
    }

    /**
     * Fetches historical candles for an explicit `[fromMillis, toMillis]` window so chart open and
     * WebSocket reconnect can backfill exact missing gaps without inventing bars.
     */
    suspend fun fetchRange(
        instrument: Instrument,
        tf: Timeframe,
        fromMillis: Long,
        toMillis: Long,
        background: Boolean = false
    ): Result<List<Candle>> {
        if (toMillis <= fromMillis) return Result.success(emptyList())
        return when (instrument.segment) {
            MarketSegment.CRYPTO -> fetchBinanceRange(instrument, tf, fromMillis, toMillis)
            MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX ->
                fetchAngelRange(instrument, tf, fromMillis, toMillis, background)
            MarketSegment.US_STOCK, MarketSegment.FOREX ->
                Result.failure(UnsupportedOperationException("Historical range backfill unavailable for ${instrument.segment.label}"))
        }
    }

    private suspend fun fetchBinanceRange(
        instrument: Instrument,
        tf: Timeframe,
        fromMillis: Long,
        toMillis: Long
    ): Result<List<Candle>> {
        val symbol = binanceSymbol(instrument)
            ?: return Result.failure(IllegalArgumentException("${instrument.symbol} has no Binance spot history"))
        val (interval, resampleTo) = binanceIntervalFor(tf)
        val limit = if (resampleTo != null) 1000 else 600
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$BINANCE_BASE/api/v3/klines?symbol=$symbol&interval=$interval&startTime=$fromMillis&endTime=$toMillis&limit=$limit")
                    .get()
                    .build()
                val base = http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Binance klines HTTP ${resp.code}")
                    parseBinanceKlines(resp.body?.string().orEmpty())
                }
                if (resampleTo != null) CandleResampler.resample(base, resampleTo, MarketSegment.CRYPTO) else base
            }
        }
    }

    private suspend fun fetchAngelRange(
        instrument: Instrument,
        tf: Timeframe,
        fromMillis: Long,
        toMillis: Long,
        background: Boolean
    ): Result<List<Candle>> {
        val angel = feedFactory.getAngelOneFeed()
            ?: return Result.failure(IllegalStateException("Angel One feed unavailable"))
        val spec = angelIntervalFor(tf)
            ?: return Result.failure(IllegalArgumentException("Second-based intervals require tick feed"))
        val (interval, _, resampleTo) = spec
        return angel.fetchHistoricalCandles(instrument.symbol, interval, fromMillis, toMillis, background).map { base ->
            if (resampleTo != null) CandleResampler.resample(base, resampleTo, instrument.segment) else base
        }
    }

    private fun binanceIntervalFor(tf: Timeframe): Pair<String, Timeframe?> = when (tf) {
        Timeframe.S1 -> "1s" to null
        Timeframe.S5 -> "1s" to Timeframe.S5
        Timeframe.S15 -> "1s" to Timeframe.S15
        Timeframe.S30 -> "1s" to Timeframe.S30
        Timeframe.M1 -> "1m" to null
        Timeframe.M3 -> "3m" to null
        Timeframe.M5 -> "5m" to null
        Timeframe.M10 -> "5m" to Timeframe.M10
        Timeframe.M15 -> "15m" to null
        Timeframe.M30 -> "30m" to null
        Timeframe.M45 -> "15m" to Timeframe.M45
        Timeframe.H1 -> "1h" to null
        Timeframe.M75 -> "15m" to Timeframe.M75
        Timeframe.M125 -> "5m" to Timeframe.M125
        Timeframe.H4 -> "4h" to null
        Timeframe.D1 -> "1d" to null
        Timeframe.W1 -> "1w" to null
        Timeframe.MN1 -> "1M" to null
        Timeframe.Q1 -> "1M" to Timeframe.Q1
    }

    private fun angelIntervalFor(tf: Timeframe): Triple<String, Long, Timeframe?>? = when (tf) {
        Timeframe.S1, Timeframe.S5, Timeframe.S15, Timeframe.S30 -> null
        Timeframe.M1 -> Triple("ONE_MINUTE", 7L, null)
        Timeframe.M3 -> Triple("THREE_MINUTE", 15L, null)
        Timeframe.M5 -> Triple("FIVE_MINUTE", 30L, null)
        Timeframe.M10 -> Triple("TEN_MINUTE", 45L, null)
        Timeframe.M15 -> Triple("FIFTEEN_MINUTE", 60L, null)
        Timeframe.M30 -> Triple("THIRTY_MINUTE", 90L, null)
        Timeframe.M45 -> Triple("FIFTEEN_MINUTE", 90L, Timeframe.M45)
        Timeframe.H1 -> Triple("ONE_HOUR", 180L, null)
        Timeframe.M75 -> Triple("FIFTEEN_MINUTE", 150L, Timeframe.M75)
        Timeframe.M125 -> Triple("FIVE_MINUTE", 95L, Timeframe.M125)
        Timeframe.H4 -> Triple("ONE_HOUR", 365L, Timeframe.H4)
        Timeframe.D1 -> Triple("ONE_DAY", 730L, null)
        Timeframe.W1 -> Triple("ONE_DAY", 1900L, Timeframe.W1)
        Timeframe.MN1 -> Triple("ONE_DAY", 1900L, Timeframe.MN1)
        Timeframe.Q1 -> Triple("ONE_DAY", 1990L, Timeframe.Q1)
    }

    // ------------------------------------------------------------------ Angel One

    private suspend fun fetchAngel(instrument: Instrument, tf: Timeframe, nowMillis: Long, background: Boolean): Result<List<Candle>> {
        val angel = feedFactory.getAngelOneFeed()
            ?: return Result.failure(IllegalStateException("Angel One feed unavailable"))
        val spec = angelIntervalFor(tf)
            ?: return Result.failure(IllegalArgumentException("Second-based intervals require tick feed"))
        val (interval, days, resampleTo) = spec
        val from = nowMillis - TimeUnit.DAYS.toMillis(days)
        return angel.fetchHistoricalCandles(instrument.symbol, interval, from, nowMillis, background).map { base ->
            if (resampleTo != null) CandleResampler.resample(base, resampleTo, instrument.segment) else base
        }
    }

    companion object {
        private const val BINANCE_BASE = "https://data-api.binance.vision"
        private val BINANCE_SYMBOL = Regex("^[A-Z0-9]{2,15}(USDT|USDC|FDUSD|BTC|ETH)$")

        /**
         * Kline row: [openTime, open, high, low, close, volume, closeTime, quoteVolume, trades,
         * takerBuyBaseVolume, takerBuyQuoteVolume, ignore]. Delta = takerBuy − (volume − takerBuy).
         */
        internal fun parseBinanceKlines(body: String): List<Candle> {
            val rows = JSONArray(body)
            val byTs = LinkedHashMap<Long, Candle>(rows.length())
            for (i in 0 until rows.length()) {
                val r = rows.optJSONArray(i) ?: continue
                if (r.length() < 6) continue
                val openTime = r.optLong(0, -1L)
                val o = r.optString(1).toDoubleOrNull() ?: continue
                val h = r.optString(2).toDoubleOrNull() ?: continue
                val l = r.optString(3).toDoubleOrNull() ?: continue
                val c = r.optString(4).toDoubleOrNull() ?: continue
                val v = r.optString(5).toDoubleOrNull() ?: 0.0
                val takerBuy = if (r.length() > 9) r.optString(9).toDoubleOrNull() else null
                if (openTime <= 0L) continue
                val raw = Candle(
                    timestamp = Instant.ofEpochMilli(openTime),
                    open = o,
                    high = h,
                    low = l,
                    close = c,
                    volume = if (v.isFinite()) v else 0.0,
                    delta = takerBuy?.takeIf { it.isFinite() }?.let { 2.0 * it - v }
                )
                val normalized = com.example.domain.signal.CandleValidation.normalizeCandle(raw) ?: continue
                byTs[normalized.timestamp.toEpochMilli()] = normalized
            }
            return byTs.entries.sortedBy { it.key }.map { it.value }
        }
    }
}
