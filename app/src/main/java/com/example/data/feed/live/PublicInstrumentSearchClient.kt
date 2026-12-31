package com.example.data.feed.live

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Lightweight public instrument search & quote resolver backed by Yahoo Finance's public endpoints.
 * Supplements Angel One's OpenAPIScripMaster so users can find and add ANY global stock, index,
 * NSE/BSE equity, crypto pair, or forex pair even without broker login credentials.
 */
object PublicInstrumentSearchClient {

    const val YAHOO_TOKEN_PREFIX = "YAHOO:"
    const val CUSTOM_TOKEN_PREFIX = "CUSTOM:"

    private val SEARCH_ENDPOINTS = listOf(
        "https://query1.finance.yahoo.com/v1/finance/search",
        "https://query2.finance.yahoo.com/v1/finance/search"
    )

    private val CHART_ENDPOINTS = listOf(
        "https://query1.finance.yahoo.com/v8/finance/chart/",
        "https://query2.finance.yahoo.com/v8/finance/chart/"
    )

    suspend fun search(
        rawQuery: String,
        segmentFilter: MarketSegment? = null,
        typeFilter: InstrumentType? = null,
        limit: Int = 20
    ): List<AngelScripSearchResult> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.length < 2) return@withContext emptyList()

        val encoded = URLEncoder.encode(query, "UTF-8")
        var body: String? = null
        for (base in SEARCH_ENDPOINTS) {
            body = httpGet("$base?q=$encoded&quotesCount=25&newsCount=0&enableFuzzyQuery=true")
            if (!body.isNullOrBlank()) break
        }
        if (body.isNullOrBlank()) return@withContext emptyList()

        val results = mutableListOf<AngelScripSearchResult>()
        val seen = HashSet<String>()
        runCatching {
            val root = JSONObject(body)
            val quotes = root.optJSONArray("quotes") ?: return@runCatching
            for (i in 0 until quotes.length()) {
                val obj = quotes.optJSONObject(i) ?: continue
                val rawYahooSym = obj.optString("symbol").trim()
                if (rawYahooSym.isBlank()) continue
                val quoteType = obj.optString("quoteType").uppercase(Locale.US)
                if (quoteType !in setOf("EQUITY", "ETF", "INDEX", "CRYPTOCURRENCY", "CURRENCY", "FUTURE", "MUTUALFUND")) {
                    continue
                }
                val exchange = obj.optString("exchange").uppercase(Locale.US)
                val shortName = obj.optString("shortname")
                    .ifBlank { obj.optString("longname") }
                    .ifBlank { rawYahooSym }

                val mapped = mapYahooQuote(
                    yahooSymbol = rawYahooSym,
                    exchange = exchange,
                    quoteType = quoteType,
                    displayName = shortName
                ) ?: continue

                if (segmentFilter != null && mapped.segment != segmentFilter) continue
                if (typeFilter != null && mapped.instrumentType != typeFilter) continue
                if (seen.add(mapped.symbol)) {
                    results.add(mapped)
                    if (results.size >= limit) break
                }
            }
        }
        results
    }

    suspend fun fetchPublicQuote(yahooSymbol: String): AngelQuoteSnapshot? = withContext(Dispatchers.IO) {
        val clean = yahooSymbol.trim()
        if (clean.isBlank()) return@withContext null
        val encoded = URLEncoder.encode(clean, "UTF-8")
        var body: String? = null
        for (base in CHART_ENDPOINTS) {
            body = httpGet("$base$encoded?interval=1d&range=5d")
            if (!body.isNullOrBlank()) break
        }
        if (body.isNullOrBlank()) return@withContext null

        runCatching {
            val root = JSONObject(body)
            val resultArr = root.optJSONObject("chart")?.optJSONArray("result") ?: return@runCatching null
            val first = resultArr.optJSONObject(0) ?: return@runCatching null
            val meta = first.optJSONObject("meta") ?: return@runCatching null
            val price = meta.optDouble("regularMarketPrice", Double.NaN)
            if (price.isNaN() || price <= 0.0) return@runCatching null

            val prev = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose", price))
                .takeIf { !it.isNaN() && it > 0.0 } ?: price
            val high = meta.optDouble("regularMarketDayHigh", price)
                .takeIf { !it.isNaN() && it > 0.0 } ?: price
            val low = meta.optDouble("regularMarketDayLow", price)
                .takeIf { !it.isNaN() && it > 0.0 } ?: price
            val vol = meta.optLong("regularMarketVolume", 0L).takeIf { it > 0L }

            AngelQuoteSnapshot(
                ltp = toPrice(price),
                high = toPrice(high),
                low = toPrice(low),
                close = toPrice(prev),
                tradeVolume = vol
            )
        }.getOrNull()
    }

    data class FreePublicQuoteData(
        val price: Double,
        val priceChange12mPct: Double?,
        val dailyBars: List<com.example.domain.screener.DailyOhlcvBar> = emptyList()
    )

    /**
     * Free public quote fallback (Yahoo Finance v8 chart, 1Y range) used when no broker feed is
     * connected. Returns current price, 12-month percentage change, and daily OHLCV bars for
     * read-only VCP contraction scoring without touching broker creds.
     */
    suspend fun fetchPublicQuoteWith1yChange(yahooSymbol: String): FreePublicQuoteData? = withContext(Dispatchers.IO) {
        val clean = yahooSymbol.trim()
        if (clean.isBlank()) return@withContext null
        val encoded = URLEncoder.encode(clean, "UTF-8")
        var body: String? = null
        for (base in CHART_ENDPOINTS) {
            body = httpGet("$base$encoded?interval=1d&range=1y")
            if (!body.isNullOrBlank()) break
        }
        if (body.isNullOrBlank()) return@withContext null

        runCatching {
            val root = JSONObject(body)
            val first = root.optJSONObject("chart")
                ?.optJSONArray("result")
                ?.optJSONObject(0) ?: return@runCatching null
            val meta = first.optJSONObject("meta") ?: return@runCatching null
            val price = meta.optDouble("regularMarketPrice", Double.NaN)
            if (price.isNaN() || !price.isFinite() || price <= 0.0) return@runCatching null

            val timestamps = first.optJSONArray("timestamp")
            val quoteObj = first.optJSONObject("indicators")
                ?.optJSONArray("quote")
                ?.optJSONObject(0)
            val highs = quoteObj?.optJSONArray("high")
            val lows = quoteObj?.optJSONArray("low")
            val closes = quoteObj?.optJSONArray("close")
            val volumes = quoteObj?.optJSONArray("volume")
            var firstValidClose: Double? = null
            val dailyBars = ArrayList<com.example.domain.screener.DailyOhlcvBar>()
            if (closes != null) {
                for (i in 0 until closes.length()) {
                    val c = closes.optDouble(i, Double.NaN)
                    if (!c.isNaN() && c.isFinite() && c > 0.0) {
                        if (firstValidClose == null) firstValidClose = c
                        val h = highs?.optDouble(i, c)?.takeIf { !it.isNaN() && it.isFinite() && it > 0.0 } ?: c
                        val l = lows?.optDouble(i, c)?.takeIf { !it.isNaN() && it.isFinite() && it > 0.0 } ?: c
                        val v = volumes?.optDouble(i, 0.0)?.takeIf { !it.isNaN() && it.isFinite() && it >= 0.0 } ?: 0.0
                        val tsSec = timestamps?.optLong(i, 0L) ?: 0L
                        val epochDay = if (tsSec > 0L) tsSec / 86_400L else 0L
                        val safeHigh = maxOf(h, l, c)
                        val safeLow = minOf(h, l, c)
                        dailyBars.add(
                            com.example.domain.screener.DailyOhlcvBar(
                                high = safeHigh,
                                low = safeLow,
                                close = c,
                                volume = v,
                                epochDay = epochDay
                            )
                        )
                    }
                }
            }
            val baseClose = firstValidClose ?: meta.optDouble("chartPreviousClose", Double.NaN)
                .takeIf { !it.isNaN() && it.isFinite() && it > 0.0 }
            val chg12m = baseClose?.let { ((price - it) / it) * 100.0 }
            FreePublicQuoteData(
                price = price,
                priceChange12mPct = chg12m,
                dailyBars = dailyBars
            )
        }.getOrNull()
    }

    fun resolveYahooSymbolForAppSymbol(symbol: String, segment: MarketSegment): String {
        val clean = symbol.trim().uppercase(Locale.US)
        return when (segment) {
            MarketSegment.NSE -> when (clean) {
                "NIFTY", "NIFTY50" -> "^NSEI"
                "BANKNIFTY" -> "^NSEBANK"
                "INDIAVIX" -> "^INDIAVIX"
                else -> if (clean.endsWith(".NS")) clean else "$clean.NS"
            }
            MarketSegment.BSE -> when (clean) {
                "SENSEX" -> "^BSESN"
                else -> {
                    val base = clean.removePrefix("BSE:")
                    if (base.endsWith(".BO")) base else "$base.BO"
                }
            }
            MarketSegment.CRYPTO -> {
                val base = clean.removeSuffix("USDT").removeSuffix("-USD")
                "$base-USD"
            }
            MarketSegment.FOREX -> {
                if (clean.endsWith("=X")) clean else "$clean=X"
            }
            MarketSegment.US_STOCK -> clean
            MarketSegment.MCX -> when {
                clean.contains("GOLD") -> "GC=F"
                clean.contains("SILVER") -> "SI=F"
                clean.contains("CRUDE") -> "CL=F"
                clean.contains("NATURALGAS") -> "NG=F"
                clean.contains("COPPER") -> "HG=F"
                else -> "$clean.NS"
            }
        }
    }

    private fun mapYahooQuote(
        yahooSymbol: String,
        exchange: String,
        quoteType: String,
        displayName: String
    ): AngelScripSearchResult? {
        val upper = yahooSymbol.uppercase(Locale.US)
        val segment: MarketSegment
        val appSymbol: String
        val exchangeLabel: String
        val exchangeTypeCode: Int
        val instrumentType: InstrumentType
        val tickSize: BigDecimal

        when {
            upper.endsWith(".NS") || exchange == "NSI" || exchange == "NSE" -> {
                segment = MarketSegment.NSE
                appSymbol = upper.removeSuffix(".NS")
                exchangeLabel = "NSE"
                exchangeTypeCode = 1
                instrumentType = InstrumentType.STOCK
                tickSize = BigDecimal("0.05")
            }
            upper.endsWith(".BO") || exchange == "BSE" || exchange == "BOM" -> {
                segment = MarketSegment.BSE
                val base = upper.removeSuffix(".BO")
                appSymbol = "BSE:$base"
                exchangeLabel = "BSE"
                exchangeTypeCode = 3
                instrumentType = InstrumentType.STOCK
                tickSize = BigDecimal("0.05")
            }
            quoteType == "CRYPTOCURRENCY" || exchange == "CCC" || upper.endsWith("-USD") -> {
                segment = MarketSegment.CRYPTO
                val base = upper.removeSuffix("-USD").removeSuffix("-USDT")
                if (base.isBlank() || base.length > 10) return null
                appSymbol = "${base}USDT"
                exchangeLabel = "CRYPTO"
                exchangeTypeCode = 0
                instrumentType = InstrumentType.STOCK
                tickSize = BigDecimal("0.01")
            }
            quoteType == "CURRENCY" || exchange == "CCY" || upper.endsWith("=X") -> {
                segment = MarketSegment.FOREX
                appSymbol = upper.removeSuffix("=X")
                if (appSymbol.length < 3 || appSymbol.length > 8) return null
                exchangeLabel = "FOREX"
                exchangeTypeCode = 0
                instrumentType = InstrumentType.STOCK
                tickSize = BigDecimal("0.0001")
            }
            quoteType == "FUTURE" || upper.endsWith("=F") -> {
                segment = MarketSegment.MCX
                appSymbol = upper.removeSuffix("=F")
                exchangeLabel = exchange.ifBlank { "FUT" }
                exchangeTypeCode = 5
                instrumentType = InstrumentType.FUTURES
                tickSize = BigDecimal("0.05")
            }
            exchange in setOf("NMS", "NYQ", "NGM", "PCX", "BTS", "ASE", "NCM", "NAS", "NYSE", "NASDAQ", "ARCX") ||
                quoteType in setOf("EQUITY", "ETF", "INDEX") -> {
                segment = MarketSegment.US_STOCK
                appSymbol = upper.removePrefix("^")
                exchangeLabel = when (exchange) {
                    "NMS", "NGM", "NCM", "NAS" -> "NASDAQ"
                    "NYQ" -> "NYSE"
                    "PCX", "ARCX" -> "ARCA"
                    else -> exchange.ifBlank { "US" }
                }
                exchangeTypeCode = 0
                instrumentType = InstrumentType.STOCK
                tickSize = BigDecimal("0.01")
            }
            else -> return null
        }

        return AngelScripSearchResult(
            exchange = exchangeLabel,
            tradingSymbol = appSymbol,
            symbol = appSymbol,
            symbolToken = "$YAHOO_TOKEN_PREFIX$yahooSymbol",
            displayName = displayName,
            segment = segment,
            instrumentType = instrumentType,
            lotSize = 1,
            tickSize = tickSize,
            expiryLabel = null,
            strikePrice = null,
            optionType = null,
            exchangeTypeCode = exchangeTypeCode
        )
    }

    private fun toPrice(value: Double): BigDecimal {
        val scale = if (value < 1.0) 4 else 2
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP)
    }

    private fun httpGet(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_500
                readTimeout = 4_500
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android 14; Mobile) PaperPulse/1.0")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
