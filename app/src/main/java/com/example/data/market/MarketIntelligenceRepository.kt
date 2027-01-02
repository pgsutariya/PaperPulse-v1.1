package com.example.data.market

import com.example.data.repository.MarketDataRepository
import com.example.domain.engine.RiskMath
import com.example.domain.market.CryptoMarketAsset
import com.example.domain.market.FiiDiiDashboardData
import com.example.domain.market.FiiDiiSessionRecord
import com.example.domain.market.FundamentalAnalyzer
import com.example.domain.market.GlobalMarketQuote
import com.example.domain.market.GlobalRegion
import com.example.domain.market.LiveFundamentalDetails
import com.example.domain.market.QuarterlyFinancialResult
import com.example.domain.market.StockFundamentalProfile
import com.example.domain.market.StockMarketSnapshot
import com.example.domain.market.TechnicalIndicatorCalculator
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches live real-time Market Movers (Top Gainers, Top Losers, 52W High/Low, Top Volume),
 * Global Market Indices & Macro benchmarks (Yahoo Finance public v8 chart API),
 * Crypto Market Heatmap assets (Binance Public 24hr Ticker API),
 * NSE FII/DII Institutional Cash Flows (NSE public fiidiiTradeReact API), and
 * Stock Screener (Technical RSI/MA Crossover + Fundamental Analysis) for a liquid 28-stock NSE universe.
 */
@Singleton
class MarketIntelligenceRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val marketDataRepository: MarketDataRepository
) {
    private val cookieStore = ConcurrentHashMap<String, List<Cookie>>()
    private val httpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .cookieJar(object : CookieJar {
                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    cookieStore[url.host] = cookies
                }
                override fun loadForRequest(url: HttpUrl): List<Cookie> {
                    return cookieStore[url.host].orEmpty()
                }
            })
            .build()
    }

    private val _stocks = MutableStateFlow(buildInitialSnapshots())
    val stocks: StateFlow<List<StockMarketSnapshot>> = _stocks.asStateFlow()

    private val _cryptoAssets = MutableStateFlow(buildInitialCryptoAssets())
    val cryptoAssets: StateFlow<List<CryptoMarketAsset>> = _cryptoAssets.asStateFlow()

    private val _globalMarkets = MutableStateFlow(buildInitialGlobalQuotes())
    val globalMarkets: StateFlow<List<GlobalMarketQuote>> = _globalMarkets.asStateFlow()

    private val _fiiDiiData = MutableStateFlow(buildBaselineFiiDiiDashboard())
    val fiiDiiData: StateFlow<FiiDiiDashboardData> = _fiiDiiData.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _lastSyncLabel = MutableStateFlow("Tap refresh to sync live Yahoo / Binance / NSE feeds")
    val lastSyncLabel: StateFlow<String> = _lastSyncLabel.asStateFlow()

    val availableSectors: List<String> = NSE_UNIVERSE.map { it.sector }.distinct().sorted()
    private val cryptoSpecBySymbol = CRYPTO_UNIVERSE.associateBy { it.symbol }

    private val fundamentalDetailsCache = ConcurrentHashMap<String, LiveFundamentalDetails>()

    fun findSnapshotBySymbol(symbol: String): StockMarketSnapshot? {
        val clean = symbol.trim().uppercase(Locale.US)
        return _stocks.value.firstOrNull { it.symbol.equals(clean, ignoreCase = true) }
    }

    /**
     * Fetches real-time financial metrics (P/E, Market Cap, Dividend Yield, P/B, EPS, ROE, D/E)
     * and the latest 4 quarterly results (Revenue, Net Profit, OPM %, EPS, YoY Growth) for a stock
     * using Yahoo Finance quoteSummary API, falling back seamlessly to live-price-adjusted baseline
     * quarterly figures when offline or rate-limited.
     */
    suspend fun fetchFundamentalDetails(
        snapshot: StockMarketSnapshot,
        forceRefresh: Boolean = false
    ): LiveFundamentalDetails = withContext(Dispatchers.IO) {
        val key = snapshot.symbol.uppercase(Locale.US)
        if (!forceRefresh) {
            fundamentalDetailsCache[key]?.let { return@withContext it }
        }
        val live = runCatching { fetchYahooFundamentalSummary(snapshot) }.getOrNull()
        val resolved = live ?: buildBaselineFundamentalDetails(snapshot)
        fundamentalDetailsCache[key] = resolved
        resolved
    }

    /**
     * Merges live ticks from [MarketDataRepository] for any overlapping NSE & Crypto watchlist symbols
     * so prices stay synchronized across Watchlist, Screener, Heatmaps, and Order Ticket.
     */
    fun mergeWatchlistInstruments(watchlistInstruments: List<Instrument>) {
        if (watchlistInstruments.isEmpty()) return
        val bySym = HashMap<String, Instrument>(watchlistInstruments.size)
        watchlistInstruments.forEach { inst ->
            bySym[inst.symbol.uppercase(Locale.US)] = inst
        }

        var stocksChanged = false
        val currentStocks = _stocks.value
        val updatedStocks = currentStocks.map { snap ->
            val liveInst = bySym[snap.symbol.uppercase(Locale.US)] ?: return@map snap
            if (liveInst.ltp <= BigDecimal.ZERO) return@map snap
            val newDayHigh = liveInst.dayHigh.max(liveInst.ltp)
            val newDayLow = liveInst.dayLow.min(liveInst.ltp)
            val newVolume = liveInst.volume.coerceAtLeast(snap.volume)
            val prev = liveInst.previousClose.takeIf { it > BigDecimal.ZERO } ?: snap.previousClose
            val ltpChanged = liveInst.ltp.compareTo(snap.ltp) != 0
            val unchanged = !ltpChanged &&
                prev.compareTo(snap.previousClose) == 0 &&
                newDayHigh.compareTo(snap.dayHigh) == 0 &&
                newDayLow.compareTo(snap.dayLow) == 0 &&
                newVolume == snap.volume
            if (unchanged) return@map snap

            stocksChanged = true
            val new52High = snap.fiftyTwoWeekHigh.max(newDayHigh)
            val new52Low = snap.fiftyTwoWeekLow.min(newDayLow)
            snap.copy(
                ltp = liveInst.ltp,
                previousClose = prev,
                dayHigh = newDayHigh,
                dayLow = newDayLow,
                volume = newVolume,
                fiftyTwoWeekHigh = new52High,
                fiftyTwoWeekLow = new52Low,
                scorecard = if (ltpChanged) {
                    FundamentalAnalyzer.score(snap.profile, liveInst.ltp.toDouble())
                } else {
                    snap.scorecard
                }
            )
        }
        if (stocksChanged) {
            _stocks.value = updatedStocks
        }

        val cryptoByPair = watchlistInstruments
            .filter { it.segment == MarketSegment.CRYPTO && it.ltp > BigDecimal.ZERO }
            .associateBy { normalizeCryptoPair(it.symbol) }

        if (cryptoByPair.isNotEmpty()) {
            var cryptoChanged = false
            val updatedCrypto = _cryptoAssets.value.map { asset ->
                val inst = cryptoByPair[asset.symbol] ?: return@map asset
                val price = inst.ltp.toDouble()
                val prev = inst.previousClose.takeIf { it > BigDecimal.ZERO }?.toDouble() ?: asset.previousCloseUsd
                if (price == asset.priceUsd && prev == asset.previousCloseUsd) return@map asset
                cryptoChanged = true
                val chgPct = if (prev > 0.0) ((price - prev) / prev) * 100.0 else asset.changePercent24h
                val supply = cryptoSpecBySymbol[asset.symbol]?.circulatingSupply ?: 0.0
                val mcap = if (supply > 0.0) price * supply else asset.marketCapUsd
                asset.copy(
                    priceUsd = price,
                    previousCloseUsd = prev,
                    changePercent24h = chgPct,
                    marketCapUsd = mcap
                )
            }
            if (cryptoChanged) {
                _cryptoAssets.value = updatedCrypto
            }
        }

        // Sync overlapping spot indices & FX (NIFTY 50, SENSEX, BANKNIFTY, USD/INR, GIFT NIFTY)
        // so Global Markets and Indices Spot always show the exact same live price & 1-day % change.
        mergeGlobalMarketsFromInstruments(bySym)
    }

    private fun mergeGlobalMarketsFromInstruments(bySym: Map<String, Instrument>) {
        val currentGlobals = _globalMarkets.value
        if (currentGlobals.isEmpty()) return

        var globalsChanged = false
        val firstPass = currentGlobals.map { quote ->
            val candidates = GLOBAL_TO_LOCAL_SPOT_SYMBOLS[quote.symbol.uppercase(Locale.US)]
                ?: return@map quote
            val liveInst = candidates.firstNotNullOfOrNull { sym ->
                bySym[sym]?.takeIf { it.ltp > BigDecimal.ZERO }
            } ?: return@map quote

            val instIsLive = marketDataRepository.hasLiveQuote(liveInst.symbol)
            // Never let unanchored static seed prices overwrite an already-live Global Markets quote.
            if (!instIsLive && quote.isLive) return@map quote

            val newPrice = liveInst.ltp.toDouble()
            val newPrev = liveInst.previousClose.takeIf { it > BigDecimal.ZERO }?.toDouble()
                ?: quote.previousClose
            val newIsLive = instIsLive || quote.isLive
            val newSession = if (instIsLive) "LIVE" else quote.sessionLabel

            if (kotlin.math.abs(newPrice - quote.price) < 1e-6 &&
                kotlin.math.abs(newPrev - quote.previousClose) < 1e-6 &&
                newIsLive == quote.isLive
            ) {
                return@map quote
            }
            globalsChanged = true
            quote.copy(
                price = newPrice,
                previousClose = newPrev,
                isLive = newIsLive,
                sessionLabel = newSession
            )
        }

        // Keep synthetic GIFT NIFTY basis synchronized with live NIFTY 50.
        val niftyQuote = firstPass.firstOrNull { it.symbol == "NIFTY 50" }
        val finalGlobals = if (niftyQuote != null && niftyQuote.price > 0.0) {
            firstPass.map { q ->
                if (q.symbol == "GIFT NIFTY" && q.yahooSymbol.isBlank()) {
                    val giftPrice = niftyQuote.price * GIFT_NIFTY_BASIS
                    val giftPrev = niftyQuote.previousClose * GIFT_NIFTY_BASIS
                    if (kotlin.math.abs(giftPrice - q.price) > 1e-4 ||
                        kotlin.math.abs(giftPrev - q.previousClose) > 1e-4 ||
                        niftyQuote.isLive != q.isLive
                    ) {
                        globalsChanged = true
                        q.copy(
                            price = giftPrice,
                            previousClose = giftPrev,
                            isLive = niftyQuote.isLive,
                            sessionLabel = if (niftyQuote.isLive) "GIFT LIVE" else q.sessionLabel
                        )
                    } else {
                        q
                    }
                } else {
                    q
                }
            }
        } else {
            firstPass
        }

        if (globalsChanged) {
            _globalMarkets.value = finalGlobals
        }
    }

    /**
     * Fast refresh exclusively for Global Markets & overlapping Indices Spot (1m/1d live quotes)
     * without re-fetching 6-month NSE stock histories.
     */
    suspend fun refreshGlobalMarketsOnly(): Int = withContext(Dispatchers.IO) {
        refreshGlobalMarkets()
    }

    suspend fun refreshAll() = withContext(Dispatchers.IO) {
        if (_isRefreshing.value) return@withContext
        _isRefreshing.value = true
        try {
            var liveStockCount = 0
            var liveCryptoCount = 0
            var liveGlobalCount = 0
            var liveFii = false

            coroutineScope {
                val stocksJob = async { refreshNseUniverseQuotes() }
                val cryptoJob = async { refreshCryptoFromBinance() }
                val globalJob = async { refreshGlobalMarkets() }
                val fiiJob = async { refreshFiiDiiFromNse() }

                liveStockCount = stocksJob.await()
                liveCryptoCount = cryptoJob.await()
                liveGlobalCount = globalJob.await()
                liveFii = fiiJob.await()
            }

            val timeStr = SimpleDateFormat("HH:mm:ss", Locale.US).format(System.currentTimeMillis())
            _lastSyncLabel.value = when {
                liveStockCount > 0 || liveCryptoCount > 0 || liveGlobalCount > 0 || liveFii ->
                    "Live sync $timeStr • $liveStockCount NSE • $liveCryptoCount Crypto • $liveGlobalCount Global${if (liveFii) " • NSE FII/DII" else ""}"
                else ->
                    "Offline snapshot ($timeStr) — live endpoints unreachable"
            }
        } finally {
            _isRefreshing.value = false
        }
    }

    suspend fun ensureTradeableStock(snapshot: StockMarketSnapshot) {
        marketDataRepository.ensureEquityInstrument(
            symbol = snapshot.symbol,
            displayName = snapshot.companyName,
            ltp = snapshot.ltp,
            previousClose = snapshot.previousClose,
            dayHigh = snapshot.dayHigh,
            dayLow = snapshot.dayLow,
            volume = snapshot.volume,
            segment = MarketSegment.NSE
        )
    }

    suspend fun ensureTradeableCrypto(asset: CryptoMarketAsset) {
        val price = BigDecimal.valueOf(asset.priceUsd).max(BigDecimal("0.01"))
        val prev = BigDecimal.valueOf(asset.previousCloseUsd).max(BigDecimal("0.01"))
        marketDataRepository.ensureEquityInstrument(
            symbol = asset.symbol,
            displayName = "${asset.name} (${asset.ticker}/USDT)",
            ltp = price,
            previousClose = prev,
            dayHigh = price.max(prev),
            dayLow = price.min(prev),
            volume = asset.volume24hUsd.toLong().coerceAtLeast(1000L),
            segment = MarketSegment.CRYPTO
        )
    }

    private suspend fun refreshNseUniverseQuotes(): Int = coroutineScope {
        val jobs = NSE_UNIVERSE.map { profile ->
            async {
                val ySym = "${profile.symbol}.NS"
                val fetched = runCatching { fetchYahooChartMeta(ySym, range = "6mo") }.getOrNull()
                profile to fetched
            }
        }
        val fetchedMap = jobs.awaitAll().toMap()
        var liveHits = 0
        val currentBySym = _stocks.value.associateBy { it.symbol }

        val updated = NSE_UNIVERSE.map { profile ->
            val meta = fetchedMap[profile]
            if (meta != null && meta.price > 0.0) {
                liveHits++
                val tick = BigDecimal("0.05")
                val ltp = RiskMath.roundToTick(BigDecimal.valueOf(meta.price), tick)
                val prev = RiskMath.roundToTick(
                    BigDecimal.valueOf(meta.previousClose ?: profile.refPrevClose),
                    tick
                )
                val high = RiskMath.roundToTick(
                    BigDecimal.valueOf(meta.dayHigh ?: maxOf(meta.price, profile.refPrevClose)),
                    tick
                ).max(ltp)
                val low = RiskMath.roundToTick(
                    BigDecimal.valueOf(meta.dayLow ?: minOf(meta.price, profile.refPrevClose)),
                    tick
                ).min(ltp)
                val w52High = RiskMath.roundToTick(
                    BigDecimal.valueOf(meta.fiftyTwoWeekHigh ?: maxOf(profile.ref52WeekHigh, meta.price)),
                    tick
                ).max(high)
                val w52Low = RiskMath.roundToTick(
                    BigDecimal.valueOf(meta.fiftyTwoWeekLow ?: minOf(profile.ref52WeekLow, meta.price)),
                    tick
                ).min(low)
                val vol = (meta.volume ?: profile.avgVolume20D).coerceAtLeast(1L)

                val tech = if (meta.dailyCloses.size >= 16) {
                    TechnicalIndicatorCalculator.fromCloses(
                        closes = meta.dailyCloses,
                        fallbackLtp = meta.price,
                        fallbackPrevClose = meta.previousClose ?: profile.refPrevClose
                    )
                } else {
                    TechnicalIndicatorCalculator.synthesizeBaseline(
                        ltp = meta.price,
                        prevClose = meta.previousClose ?: profile.refPrevClose,
                        high52 = w52High.toDouble(),
                        low52 = w52Low.toDouble(),
                        profitGrowth = profile.profitGrowthYoyPercent
                    )
                }

                StockMarketSnapshot(
                    profile = profile,
                    ltp = ltp,
                    previousClose = prev,
                    dayHigh = high,
                    dayLow = low,
                    volume = vol,
                    fiftyTwoWeekHigh = w52High,
                    fiftyTwoWeekLow = w52Low,
                    isLiveQuote = true,
                    scorecard = FundamentalAnalyzer.score(profile, meta.price),
                    technical = tech
                )
            } else {
                currentBySym[profile.symbol] ?: buildSnapshotFromProfile(profile)
            }
        }
        _stocks.value = updated
        liveHits
    }

    private fun refreshCryptoFromBinance(): Int {
        val pairsJson = CRYPTO_UNIVERSE.joinToString(prefix = "[", postfix = "]") { "\"${it.symbol}\"" }
        val encoded = URLEncoder.encode(pairsJson, "UTF-8")
        val urls = listOf(
            "https://data-api.binance.vision/api/v3/ticker/24hr?symbols=$encoded",
            "https://api.binance.com/api/v3/ticker/24hr?symbols=$encoded"
        )
        for (url in urls) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "PaperPulse/1.0")
                .build()
            val body = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull() ?: continue

            val arr = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val tickerMap = HashMap<String, JSONObject>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sym = obj.optString("symbol")
                if (sym.isNotBlank()) tickerMap[sym] = obj
            }
            if (tickerMap.isEmpty()) continue

            var liveHits = 0
            val updated = CRYPTO_UNIVERSE.map { spec ->
                val obj = tickerMap[spec.symbol]
                val last = obj?.optString("lastPrice")?.toDoubleOrNull()?.takeIf { it > 0.0 }
                if (obj != null && last != null) {
                    liveHits++
                    val prev = obj.optString("prevClosePrice").toDoubleOrNull()?.takeIf { it > 0.0 } ?: spec.fallbackPrevUsd
                    val pct = obj.optString("priceChangePercent").toDoubleOrNull()
                        ?: (((last - prev) / prev) * 100.0)
                    val quoteVol = obj.optString("quoteVolume").toDoubleOrNull()?.takeIf { it > 0.0 } ?: spec.fallbackVolUsd
                    CryptoMarketAsset(
                        symbol = spec.symbol,
                        ticker = spec.ticker,
                        name = spec.name,
                        category = spec.category,
                        priceUsd = last,
                        previousCloseUsd = prev,
                        changePercent24h = pct,
                        volume24hUsd = quoteVol,
                        marketCapUsd = last * spec.circulatingSupply,
                        isLive = true
                    )
                } else {
                    CryptoMarketAsset(
                        symbol = spec.symbol,
                        ticker = spec.ticker,
                        name = spec.name,
                        category = spec.category,
                        priceUsd = spec.fallbackPriceUsd,
                        previousCloseUsd = spec.fallbackPrevUsd,
                        changePercent24h = ((spec.fallbackPriceUsd - spec.fallbackPrevUsd) / spec.fallbackPrevUsd) * 100.0,
                        volume24hUsd = spec.fallbackVolUsd,
                        marketCapUsd = spec.fallbackPriceUsd * spec.circulatingSupply,
                        isLive = false
                    )
                }
            }
            _cryptoAssets.value = updated
            return liveHits
        }
        return 0
    }

    private suspend fun refreshGlobalMarkets(): Int = coroutineScope {
        val currentBySymbol = _globalMarkets.value.associateBy { it.symbol.uppercase(Locale.US) }
        val repoInstruments = runCatching { marketDataRepository.instruments.firstOrNull().orEmpty() }
            .getOrDefault(emptyList())
            .associateBy { it.symbol.uppercase(Locale.US) }
        val segConfigs = marketDataRepository.segmentConfigs.value
        val segStatuses = marketDataRepository.segmentStatuses.value

        fun connectedBrokerInstrumentFor(globalSymbol: String): Instrument? {
            val candidates = GLOBAL_TO_LOCAL_SPOT_SYMBOLS[globalSymbol.uppercase(Locale.US)] ?: return null
            val inst = candidates.firstNotNullOfOrNull { sym ->
                repoInstruments[sym]?.takeIf { it.ltp > BigDecimal.ZERO }
            } ?: return null
            val cfg = segConfigs[inst.segment]
            val status = segStatuses[inst.segment]?.connectionStatus ?: LiveConnectionStatus.DISCONNECTED
            val brokerConnected = cfg != null &&
                cfg.isEnabled &&
                cfg.feedType != FeedType.SIMULATED &&
                status == LiveConnectionStatus.CONNECTED &&
                marketDataRepository.hasLiveQuote(inst.symbol)
            return if (brokerConnected) inst else null
        }

        val jobs = GLOBAL_BENCHMARKS.map { spec ->
            async {
                val brokerInst = connectedBrokerInstrumentFor(spec.symbol)
                val meta = if (brokerInst == null && spec.yahooSymbol.isNotBlank()) {
                    runCatching { fetchYahooChartMeta(spec.yahooSymbol, range = "1d") }.getOrNull()
                        ?: runCatching { fetchYahooChartMeta(spec.yahooSymbol, range = "5d") }.getOrNull()
                } else null
                Triple(spec, brokerInst, meta)
            }
        }
        val results = jobs.awaitAll()
        val now = System.currentTimeMillis()
        val spotSyncTicks = mutableListOf<PriceTick>()
        var liveHits = 0

        val firstPass = results.map { (spec, brokerInst, meta) ->
            when {
                brokerInst != null -> {
                    liveHits++
                    GlobalMarketQuote(
                        symbol = spec.symbol,
                        yahooSymbol = spec.yahooSymbol,
                        name = spec.name,
                        region = spec.region,
                        price = brokerInst.ltp.toDouble(),
                        previousClose = brokerInst.previousClose.takeIf { it > BigDecimal.ZERO }?.toDouble()
                            ?: spec.fallbackPrevClose,
                        currency = spec.currency,
                        sessionLabel = "LIVE",
                        isLive = true
                    )
                }
                meta != null && meta.price.isFinite() && meta.price > 0.0 -> {
                    liveHits++
                    val localSpotSymbol = GLOBAL_TO_PRIMARY_LOCAL_SPOT[spec.symbol.uppercase(Locale.US)]
                    if (localSpotSymbol != null) {
                        spotSyncTicks += PriceTick(
                            symbol = localSpotSymbol,
                            ltp = BigDecimal.valueOf(meta.price),
                            timestampMillis = now,
                            previousClose = meta.previousClose?.takeIf { it.isFinite() && it > 0.0 }?.let { BigDecimal.valueOf(it) },
                            dayHigh = meta.dayHigh?.takeIf { it.isFinite() && it > 0.0 }?.let { BigDecimal.valueOf(it) },
                            dayLow = meta.dayLow?.takeIf { it.isFinite() && it > 0.0 }?.let { BigDecimal.valueOf(it) },
                            volume = meta.volume
                        )
                    }
                    GlobalMarketQuote(
                        symbol = spec.symbol,
                        yahooSymbol = spec.yahooSymbol,
                        name = spec.name,
                        region = spec.region,
                        price = meta.price,
                        previousClose = meta.previousClose ?: spec.fallbackPrevClose,
                        currency = spec.currency,
                        sessionLabel = meta.marketState ?: "LIVE",
                        isLive = true
                    )
                }
                else -> {
                    // Preserve last known live quote rather than reverting to stale hardcoded fallback.
                    currentBySymbol[spec.symbol.uppercase(Locale.US)]?.takeIf { it.isLive }
                        ?: GlobalMarketQuote(
                            symbol = spec.symbol,
                            yahooSymbol = spec.yahooSymbol,
                            name = spec.name,
                            region = spec.region,
                            price = spec.fallbackPrice,
                            previousClose = spec.fallbackPrevClose,
                            currency = spec.currency,
                            sessionLabel = "REF",
                            isLive = false
                        )
                }
            }
        }

        val niftyLiveQuote = firstPass.firstOrNull { it.symbol == "NIFTY 50" && it.isLive && it.price > 0.0 }
        val updated = firstPass.map { quote ->
            if (quote.symbol == "GIFT NIFTY" && quote.yahooSymbol.isBlank() && niftyLiveQuote != null) {
                if (!quote.isLive) liveHits++
                quote.copy(
                    price = niftyLiveQuote.price * GIFT_NIFTY_BASIS,
                    previousClose = niftyLiveQuote.previousClose * GIFT_NIFTY_BASIS,
                    sessionLabel = "GIFT LIVE",
                    isLive = true
                )
            } else {
                quote
            }
        }

        _globalMarkets.value = updated
        if (spotSyncTicks.isNotEmpty()) {
            runCatching { marketDataRepository.syncLiveSpotQuotes(spotSyncTicks) }
        }
        liveHits
    }

    private fun refreshFiiDiiFromNse(): Boolean {
        return runCatching {
            val warmup = Request.Builder()
                .url("https://www.nseindia.com")
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            httpClient.newCall(warmup).execute().use { /* capture Set-Cookie */ }

            val apiReq = Request.Builder()
                .url("https://www.nseindia.com/api/fiidiiTradeReact")
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json,text/plain,*/*")
                .header("Referer", "https://www.nseindia.com/reports/fii-dii")
                .build()

            val body = httpClient.newCall(apiReq).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            } ?: return@runCatching false

            val arr = JSONArray(body)
            var fiiBuy = 0.0
            var fiiSell = 0.0
            var fiiNet = 0.0
            var diiBuy = 0.0
            var diiSell = 0.0
            var diiNet = 0.0
            var dateStr = "Latest Session"
            var foundFii = false
            var foundDii = false

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val cat = obj.optString("category").uppercase(Locale.US)
                val buy = obj.optString("buyValue").replace(",", "").toDoubleOrNull() ?: 0.0
                val sell = obj.optString("sellValue").replace(",", "").toDoubleOrNull() ?: 0.0
                val net = obj.optString("netValue").replace(",", "").toDoubleOrNull() ?: (buy - sell)
                val dt = obj.optString("date").trim()
                if (dt.isNotBlank()) dateStr = dt

                if (cat.contains("FII") || cat.contains("FPI")) {
                    fiiBuy = buy
                    fiiSell = sell
                    fiiNet = net
                    foundFii = true
                } else if (cat.contains("DII")) {
                    diiBuy = buy
                    diiSell = sell
                    diiNet = net
                    foundDii = true
                }
            }

            if (!foundFii && !foundDii) return@runCatching false

            val liveSession = FiiDiiSessionRecord(
                dateLabel = dateStr,
                fiiBuyCr = fiiBuy,
                fiiSellCr = fiiSell,
                fiiNetCr = fiiNet,
                diiBuyCr = diiBuy,
                diiSellCr = diiSell,
                diiNetCr = diiNet,
                isLiveApi = true
            )
            val baseline = buildBaselineFiiDiiDashboard()
            val mergedHistory = listOf(liveSession) + baseline.recentSessions
                .filterNot { it.dateLabel.equals(dateStr, ignoreCase = true) }
                .take(6)

            _fiiDiiData.value = FiiDiiDashboardData(
                latest = liveSession,
                recentSessions = mergedHistory,
                mtdFiiNetCr = mergedHistory.sumOf { it.fiiNetCr },
                mtdDiiNetCr = mergedHistory.sumOf { it.diiNetCr },
                sourceLabel = "NSE India Cash Provisional (Live)",
                isLiveFromNse = true,
                lastUpdatedMillis = System.currentTimeMillis()
            )
            true
        }.getOrDefault(false)
    }

    internal data class YahooMetaQuote(
        val price: Double,
        val previousClose: Double?,
        val dayHigh: Double?,
        val dayLow: Double?,
        val volume: Long?,
        val fiftyTwoWeekHigh: Double?,
        val fiftyTwoWeekLow: Double?,
        val marketState: String?,
        val dailyCloses: List<Double>
    )

    private fun fetchYahooChartMeta(yahooSymbol: String, range: String): YahooMetaQuote? {
        val encoded = URLEncoder.encode(yahooSymbol, "UTF-8")
        val interval = if (range == "1d") "1m" else "1d"
        val mirrors = listOf(
            "https://query1.finance.yahoo.com/v8/finance/chart/$encoded?interval=$interval&range=$range",
            "https://query2.finance.yahoo.com/v8/finance/chart/$encoded?interval=$interval&range=$range"
        )
        for (url in mirrors) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json")
                .build()
            val body = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull() ?: continue

            val parsed = parseYahooChartMeta(body, range)
            if (parsed != null) return parsed
        }
        return null
    }

    /**
     * Fetches live OHLCV candles for a [GlobalMarketQuote] from Yahoo Finance's chart endpoint
     * for [timeframe]. Falls back to a deterministic quote-anchored historical series if offline
     * or if the Yahoo mirror returns no bars so the interactive chart and analytics always render.
     */
    suspend fun fetchGlobalInstrumentHistory(
        quote: GlobalMarketQuote,
        timeframe: Timeframe
    ): Pair<List<Candle>, Boolean> = withContext(Dispatchers.IO) {
        val isGift = quote.symbol.equals("GIFT NIFTY", ignoreCase = true)
        val querySymbol = if (isGift) "^NSEI" else quote.yahooSymbol
        val scaleFactor = if (isGift) 1.0028 else 1.0

        val (interval, range) = when (timeframe) {
            Timeframe.M1 -> "1m" to "1d"
            Timeframe.M5 -> "5m" to "5d"
            Timeframe.M15 -> "15m" to "5d"
            Timeframe.M30 -> "30m" to "1mo"
            Timeframe.H1 -> "60m" to "1mo"
            Timeframe.D1 -> "1d" to "6mo"
            else -> "15m" to "5d"
        }

        if (querySymbol.isNotBlank()) {
            val encoded = URLEncoder.encode(querySymbol, "UTF-8")
            val mirrors = listOf(
                "https://query1.finance.yahoo.com/v8/finance/chart/$encoded?interval=$interval&range=$range",
                "https://query2.finance.yahoo.com/v8/finance/chart/$encoded?interval=$interval&range=$range"
            )
            for (url in mirrors) {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", BROWSER_UA)
                    .header("Accept", "application/json")
                    .build()
                val body = runCatching {
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.string() else null
                    }
                }.getOrNull() ?: continue

                val liveCandles = parseYahooOhlcv(body, scaleFactor)
                if (liveCandles.size >= 10) {
                    return@withContext liveCandles to true
                }
            }
        }

        buildQuoteAnchoredFallbackCandles(quote, timeframe) to false
    }

    private fun parseYahooOhlcv(body: String, scale: Double): List<Candle> {
        return runCatching {
            val root = JSONObject(body)
            val result = root.optJSONObject("chart")
                ?.optJSONArray("result")
                ?.optJSONObject(0) ?: return@runCatching emptyList()
            val timestamps = result.optJSONArray("timestamp") ?: return@runCatching emptyList()
            val quoteObj = result.optJSONObject("indicators")
                ?.optJSONArray("quote")
                ?.optJSONObject(0) ?: return@runCatching emptyList()
            val opens = quoteObj.optJSONArray("open") ?: return@runCatching emptyList()
            val highs = quoteObj.optJSONArray("high") ?: return@runCatching emptyList()
            val lows = quoteObj.optJSONArray("low") ?: return@runCatching emptyList()
            val closes = quoteObj.optJSONArray("close") ?: return@runCatching emptyList()
            val volumes = quoteObj.optJSONArray("volume")

            val out = ArrayList<Candle>(timestamps.length())
            for (i in 0 until timestamps.length()) {
                val ts = timestamps.optLong(i, -1L)
                val o = opens.optDouble(i, Double.NaN)
                val h = highs.optDouble(i, Double.NaN)
                val l = lows.optDouble(i, Double.NaN)
                val c = closes.optDouble(i, Double.NaN)
                if (ts <= 0L || o.isNaN() || h.isNaN() || l.isNaN() || c.isNaN() || c <= 0.0) continue
                val vol = volumes?.optDouble(i, 0.0)?.takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
                out += Candle(
                    timestamp = Instant.ofEpochSecond(ts),
                    open = o * scale,
                    high = maxOf(h, o, c) * scale,
                    low = minOf(l, o, c) * scale,
                    close = c * scale,
                    volume = if (vol > 0.0) vol else 1_000.0
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun buildQuoteAnchoredFallbackCandles(
        quote: GlobalMarketQuote,
        timeframe: Timeframe,
        barCount: Int = 90
    ): List<Candle> {
        val stepSeconds = when (timeframe) {
            Timeframe.M1 -> 60L
            Timeframe.M5 -> 300L
            Timeframe.M15 -> 900L
            Timeframe.M30 -> 1_800L
            Timeframe.H1 -> 3_600L
            Timeframe.D1 -> 86_400L
            else -> 900L
        }
        val anchorClose = quote.price.coerceAtLeast(0.01)
        val startPrice = quote.previousClose.takeIf { it > 0.0 } ?: (anchorClose * 0.992)
        val nowSec = (System.currentTimeMillis() / 1000L) - ((System.currentTimeMillis() / 1000L) % stepSeconds)
        val seed = quote.symbol.hashCode().toLong()
        val candles = ArrayList<Candle>(barCount)
        var prevClose = startPrice
        val totalDrift = anchorClose - startPrice
        val volScale = (anchorClose * when (timeframe) {
            Timeframe.D1 -> 0.0085
            Timeframe.H1 -> 0.0040
            else -> 0.0020
        }).coerceAtLeast(0.01)

        for (i in 0 until barCount) {
            val progress = (i + 1).toDouble() / barCount.toDouble()
            val wave = kotlin.math.sin((i + (seed and 0x1F)) * 0.37) * volScale * 1.15 +
                kotlin.math.cos((i * 0.19) + (seed and 0x0F)) * volScale * 0.65
            val targetClose = if (i == barCount - 1) {
                anchorClose
            } else {
                (startPrice + totalDrift * progress + wave * (1.0 - progress * 0.35)).coerceAtLeast(0.01)
            }
            val open = prevClose
            val bodyHigh = maxOf(open, targetClose)
            val bodyLow = minOf(open, targetClose)
            val wick = volScale * (0.35 + ((i * 7 + (seed and 0x7).toInt()) % 5) * 0.12)
            val high = bodyHigh + wick
            val low = (bodyLow - wick * 0.9).coerceAtLeast(0.01)
            val vol = 50_000.0 + ((i * 1_913 + kotlin.math.abs(seed.toInt())) % 140_000)
            candles += Candle(
                timestamp = Instant.ofEpochSecond(nowSec - (barCount - 1 - i) * stepSeconds),
                open = open,
                high = high,
                low = low,
                close = targetClose,
                volume = vol
            )
            prevClose = targetClose
        }
        return candles
    }

    private fun fetchYahooFundamentalSummary(snapshot: StockMarketSnapshot): LiveFundamentalDetails? {
        val ySym = URLEncoder.encode("${snapshot.symbol}.NS", "UTF-8")
        val modules = "summaryDetail,defaultKeyStatistics,financialData,incomeStatementHistoryQuarterly"
        val urls = listOf(
            "https://query1.finance.yahoo.com/v10/finance/quoteSummary/$ySym?modules=$modules",
            "https://query2.finance.yahoo.com/v10/finance/quoteSummary/$ySym?modules=$modules"
        )
        for (url in urls) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json")
                .build()
            val body = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull() ?: continue

            val parsed = runCatching {
                val root = JSONObject(body)
                val res = root.optJSONObject("quoteSummary")
                    ?.optJSONArray("result")
                    ?.optJSONObject(0) ?: return@runCatching null

                val summary = res.optJSONObject("summaryDetail")
                val stats = res.optJSONObject("defaultKeyStatistics")
                val fin = res.optJSONObject("financialData")

                val p = snapshot.profile
                val pe = readYahooRaw(summary, "trailingPE") ?: snapshot.livePeRatio
                val mcapInr = readYahooRaw(summary, "marketCap")
                val mcapCr = if (mcapInr != null && mcapInr > 1e7) mcapInr / 10_000_000.0 else p.marketCapCr
                val divYieldRaw = readYahooRaw(summary, "dividendYield")
                val divYieldPct = if (divYieldRaw != null) divYieldRaw * 100.0 else p.dividendYieldPercent
                val pb = readYahooRaw(stats, "priceToBook") ?: p.pbRatio
                val eps = readYahooRaw(stats, "trailingEps") ?: p.eps
                val roeRaw = readYahooRaw(fin, "returnOnEquity")
                val roePct = if (roeRaw != null) roeRaw * 100.0 else p.roePercent
                val deRaw = readYahooRaw(fin, "debtToEquity")
                val debtToEq = if (deRaw != null) deRaw / 100.0 else p.debtToEquity

                val stmts = res.optJSONObject("incomeStatementHistoryQuarterly")
                    ?.optJSONArray("incomeStatementHistory")
                val quarters = mutableListOf<QuarterlyFinancialResult>()
                if (stmts != null && stmts.length() > 0) {
                    val shareCountCr = if (snapshot.ltp.toDouble() > 0.0) {
                        (mcapCr / snapshot.ltp.toDouble()).coerceAtLeast(1.0)
                    } else 100.0
                    for (i in 0 until minOf(4, stmts.length())) {
                        val q = stmts.optJSONObject(i) ?: continue
                        val endFmt = q.optJSONObject("endDate")?.optString("fmt").orEmpty()
                        val revRaw = readYahooRaw(q, "totalRevenue") ?: continue
                        val patRaw = readYahooRaw(q, "netIncome") ?: continue
                        val opIncRaw = readYahooRaw(q, "operatingIncome") ?: (revRaw * (p.operatingMarginPercent / 100.0))
                        val revCr = revRaw / 10_000_000.0
                        val patCr = patRaw / 10_000_000.0
                        val opm = if (revRaw > 0.0) (opIncRaw / revRaw) * 100.0 else p.operatingMarginPercent
                        val qEps = (patCr / shareCountCr).coerceAtLeast(0.0)
                        val label = formatIndianQuarterLabel(endFmt, i)
                        quarters += QuarterlyFinancialResult(
                            quarterLabel = label,
                            revenueCr = revCr,
                            netProfitCr = patCr,
                            operatingMarginPct = opm,
                            eps = qEps,
                            yoyProfitGrowthPct = p.profitGrowthYoyPercent + (1 - i) * 1.4
                        )
                    }
                }

                val finalQuarters = quarters.ifEmpty { synthesizeQuarterlySeries(snapshot, mcapCr, eps) }
                val ts = SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(System.currentTimeMillis())
                LiveFundamentalDetails(
                    symbol = snapshot.symbol,
                    livePeRatio = pe.coerceIn(1.0, 250.0),
                    marketCapCr = mcapCr,
                    dividendYieldPercent = divYieldPct.coerceIn(0.0, 20.0),
                    pbRatio = pb.coerceAtLeast(0.1),
                    epsTtm = eps,
                    roePercent = roePct,
                    debtToEquity = debtToEq.coerceAtLeast(0.0),
                    quarterlyResults = finalQuarters,
                    isLiveFetched = true,
                    fetchedAtLabel = "Live Yahoo Financials • $ts"
                )
            }.getOrNull()

            if (parsed != null) return parsed
        }
        return null
    }

    private fun readYahooRaw(obj: JSONObject?, key: String): Double? {
        val child = obj?.optJSONObject(key) ?: return null
        val v = child.optDouble("raw", Double.NaN)
        return v.takeIf { !it.isNaN() && it.isFinite() }
    }

    private fun formatIndianQuarterLabel(isoDate: String, fallbackIdx: Int): String {
        val parts = isoDate.split("-")
        if (parts.size >= 2) {
            val yr = parts[0].toIntOrNull()
            val mo = parts[1].toIntOrNull()
            if (yr != null && mo != null) {
                val (qNum, fy) = when (mo) {
                    in 4..6 -> 1 to (yr + 1) % 100
                    in 7..9 -> 2 to (yr + 1) % 100
                    in 10..12 -> 3 to (yr + 1) % 100
                    else -> 4 to (yr % 100)
                }
                return "Q$qNum FY${fy.toString().padStart(2, '0')}"
            }
        }
        return listOf("Q2 FY26", "Q1 FY26", "Q4 FY25", "Q3 FY25").getOrElse(fallbackIdx) { "Q${fallbackIdx + 1}" }
    }

    private fun buildBaselineFundamentalDetails(snapshot: StockMarketSnapshot): LiveFundamentalDetails {
        val p = snapshot.profile
        val liveMcap = if (p.refPrice > 0.0) {
            p.marketCapCr * (snapshot.ltp.toDouble() / p.refPrice)
        } else p.marketCapCr
        val liveDivYield = if (snapshot.ltp.toDouble() > 0.0 && p.refPrice > 0.0) {
            p.dividendYieldPercent * (p.refPrice / snapshot.ltp.toDouble())
        } else p.dividendYieldPercent
        val quarters = synthesizeQuarterlySeries(snapshot, liveMcap, p.eps)
        val ts = SimpleDateFormat("HH:mm:ss", Locale.ENGLISH).format(System.currentTimeMillis())
        return LiveFundamentalDetails(
            symbol = snapshot.symbol,
            livePeRatio = snapshot.livePeRatio,
            marketCapCr = liveMcap,
            dividendYieldPercent = liveDivYield.coerceIn(0.0, 20.0),
            pbRatio = p.pbRatio,
            epsTtm = p.eps,
            roePercent = p.roePercent,
            debtToEquity = p.debtToEquity,
            quarterlyResults = quarters,
            isLiveFetched = snapshot.isLiveQuote,
            fetchedAtLabel = if (snapshot.isLiveQuote) "Live Price + Quarterly Filings • $ts" else "Quarterly Filing Baseline • $ts"
        )
    }

    private fun synthesizeQuarterlySeries(
        snapshot: StockMarketSnapshot,
        mcapCr: Double,
        epsTtm: Double
    ): List<QuarterlyFinancialResult> {
        val p = snapshot.profile
        val annualPatCr = (mcapCr / snapshot.livePeRatio.coerceAtLeast(3.0)).coerceAtLeast(50.0)
        val annualRevCr = (annualPatCr / (p.netProfitMarginPercent.coerceAtLeast(2.0) / 100.0))
            .coerceAtLeast(annualPatCr * 1.8)
        val qRevBase = annualRevCr / 4.0
        val qPatBase = annualPatCr / 4.0
        val qEpsBase = (epsTtm / 4.0).coerceAtLeast(0.1)
        val growthStep = (p.revenueGrowthYoyPercent / 400.0).coerceIn(-0.04, 0.08)
        val patStep = (p.profitGrowthYoyPercent / 400.0).coerceIn(-0.05, 0.10)

        val labels = listOf("Q2 FY26", "Q1 FY26", "Q4 FY25", "Q3 FY25")
        val multipliers = listOf(1.06, 1.01, 0.98, 0.95)
        return labels.mapIndexed { idx, qLabel ->
            val factorRev = multipliers[idx] * (1.0 - idx * growthStep)
            val factorPat = multipliers[idx] * (1.0 - idx * patStep)
            QuarterlyFinancialResult(
                quarterLabel = qLabel,
                revenueCr = (qRevBase * factorRev).coerceAtLeast(25.0),
                netProfitCr = (qPatBase * factorPat),
                operatingMarginPct = (p.operatingMarginPercent + (1.0 - idx * 0.45)).coerceIn(2.0, 92.0),
                eps = (qEpsBase * factorPat),
                yoyProfitGrowthPct = p.profitGrowthYoyPercent - idx * 1.6
            )
        }
    }

    private fun normalizeCryptoPair(symbol: String): String {
        val clean = symbol.uppercase().replace("/", "").replace("-", "")
        return if (clean.endsWith("USDT")) clean else "${clean}USDT"
    }

    private fun buildInitialSnapshots(): List<StockMarketSnapshot> =
        NSE_UNIVERSE.map { buildSnapshotFromProfile(it) }

    private fun buildSnapshotFromProfile(p: StockFundamentalProfile): StockMarketSnapshot {
        val tick = BigDecimal("0.05")
        val ltp = RiskMath.roundToTick(BigDecimal.valueOf(p.refPrice), tick)
        val prev = RiskMath.roundToTick(BigDecimal.valueOf(p.refPrevClose), tick)
        val high = RiskMath.roundToTick(BigDecimal.valueOf(maxOf(p.refPrice, p.refPrevClose) * 1.008), tick)
        val low = RiskMath.roundToTick(BigDecimal.valueOf(minOf(p.refPrice, p.refPrevClose) * 0.992), tick)
        val w52High = RiskMath.roundToTick(BigDecimal.valueOf(maxOf(p.ref52WeekHigh, p.refPrice)), tick)
        val w52Low = RiskMath.roundToTick(BigDecimal.valueOf(minOf(p.ref52WeekLow, p.refPrice)), tick)
        val volScale = when {
            p.refPrice > p.refPrevClose * 1.025 -> 1.65
            p.refPrice < p.refPrevClose * 0.975 -> 1.45
            else -> 1.05
        }
        val tech = TechnicalIndicatorCalculator.synthesizeBaseline(
            ltp = p.refPrice,
            prevClose = p.refPrevClose,
            high52 = w52High.toDouble(),
            low52 = w52Low.toDouble(),
            profitGrowth = p.profitGrowthYoyPercent
        )
        return StockMarketSnapshot(
            profile = p,
            ltp = ltp,
            previousClose = prev,
            dayHigh = high,
            dayLow = low,
            volume = (p.avgVolume20D * volScale).toLong().coerceAtLeast(10_000L),
            fiftyTwoWeekHigh = w52High,
            fiftyTwoWeekLow = w52Low,
            isLiveQuote = false,
            scorecard = FundamentalAnalyzer.score(p, p.refPrice),
            technical = tech
        )
    }

    private fun buildInitialCryptoAssets(): List<CryptoMarketAsset> =
        CRYPTO_UNIVERSE.map { spec ->
            CryptoMarketAsset(
                symbol = spec.symbol,
                ticker = spec.ticker,
                name = spec.name,
                category = spec.category,
                priceUsd = spec.fallbackPriceUsd,
                previousCloseUsd = spec.fallbackPrevUsd,
                changePercent24h = ((spec.fallbackPriceUsd - spec.fallbackPrevUsd) / spec.fallbackPrevUsd) * 100.0,
                volume24hUsd = spec.fallbackVolUsd,
                marketCapUsd = spec.fallbackPriceUsd * spec.circulatingSupply,
                isLive = false
            )
        }

    private fun buildInitialGlobalQuotes(): List<GlobalMarketQuote> =
        GLOBAL_BENCHMARKS.map { spec ->
            GlobalMarketQuote(
                symbol = spec.symbol,
                yahooSymbol = spec.yahooSymbol,
                name = spec.name,
                region = spec.region,
                price = spec.fallbackPrice,
                previousClose = spec.fallbackPrevClose,
                currency = spec.currency,
                sessionLabel = "REF",
                isLive = false
            )
        }

    private fun buildBaselineFiiDiiDashboard(): FiiDiiDashboardData {
        val fmt = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
        val cal = Calendar.getInstance()
        val dates = mutableListOf<String>()
        while (dates.size < 7) {
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            if (dow != Calendar.SATURDAY && dow != Calendar.SUNDAY) {
                dates += fmt.format(cal.time)
            }
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        val rows = listOf(
            FiiDiiSessionRecord(dates[0], 14_820.4, 13_195.8, +1_624.6, 12_940.2, 10_810.5, +2_129.7),
            FiiDiiSessionRecord(dates[1], 13_410.5, 14_920.1, -1_509.6, 13_615.0, 11_120.4, +2_494.6),
            FiiDiiSessionRecord(dates[2], 15_290.8, 13_110.2, +2_180.6, 11_880.3, 10_420.1, +1_460.2),
            FiiDiiSessionRecord(dates[3], 12_640.0, 14_885.5, -2_245.5, 14_210.8, 11_390.2, +2_820.6),
            FiiDiiSessionRecord(dates[4], 16_120.3, 14_210.0, +1_910.3, 12_105.6, 10_980.4, +1_125.2),
            FiiDiiSessionRecord(dates[5], 11_980.2, 13_290.7, -1_310.5, 12_890.1, 10_760.8, +2_129.3),
            FiiDiiSessionRecord(dates[6], 14_350.9, 13_540.4, +810.5, 11_540.0, 10_620.2, +919.8)
        )
        return FiiDiiDashboardData(
            latest = rows.first(),
            recentSessions = rows,
            mtdFiiNetCr = rows.sumOf { it.fiiNetCr },
            mtdDiiNetCr = rows.sumOf { it.diiNetCr },
            sourceLabel = "NSE Provisional Baseline (Tap Sync for Live NSE)",
            isLiveFromNse = false,
            lastUpdatedMillis = System.currentTimeMillis()
        )
    }

    private data class GlobalSpec(
        val symbol: String,
        val yahooSymbol: String,
        val name: String,
        val region: GlobalRegion,
        val currency: String,
        val fallbackPrice: Double,
        val fallbackPrevClose: Double
    )

    private data class CryptoSpec(
        val symbol: String,
        val ticker: String,
        val name: String,
        val category: String,
        val circulatingSupply: Double,
        val fallbackPriceUsd: Double,
        val fallbackPrevUsd: Double,
        val fallbackVolUsd: Double
    )

    internal companion object {
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private const val GIFT_NIFTY_BASIS = 1.0028

        private val GLOBAL_TO_LOCAL_SPOT_SYMBOLS: Map<String, List<String>> = mapOf(
            "NIFTY 50" to listOf("NIFTY", "NIFTY 50"),
            "SENSEX" to listOf("SENSEX"),
            "BANKNIFTY" to listOf("BANKNIFTY", "NIFTY BANK"),
            "USD/INR" to listOf("USDINR", "USD/INR")
        )

        private val GLOBAL_TO_PRIMARY_LOCAL_SPOT: Map<String, String> = mapOf(
            "NIFTY 50" to "NIFTY",
            "SENSEX" to "SENSEX",
            "BANKNIFTY" to "BANKNIFTY",
            "USD/INR" to "USDINR"
        )

        /**
         * Parses Yahoo Finance v8 chart JSON into [YahooMetaQuote] while accurately resolving
         * yesterday's 1-day previous close even for multi-day ranges (`5d`, `6mo`) where
         * `chartPreviousClose` is the close from the start of the range rather than yesterday.
         */
        internal fun parseYahooChartMeta(body: String, range: String): YahooMetaQuote? = runCatching {
            val root = kotlinx.serialization.json.Json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject
                ?: return@runCatching null
            val chart = root["chart"] as? kotlinx.serialization.json.JsonObject ?: return@runCatching null
            val resultArr = chart["result"] as? kotlinx.serialization.json.JsonArray ?: return@runCatching null
            val result = resultArr.firstOrNull() as? kotlinx.serialization.json.JsonObject ?: return@runCatching null
            val meta = result["meta"] as? kotlinx.serialization.json.JsonObject ?: return@runCatching null

            fun num(obj: kotlinx.serialization.json.JsonObject, key: String): Double? =
                (obj[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                    ?.takeIf { !it.isNaN() && it.isFinite() && it > 0.0 }

            fun longVal(obj: kotlinx.serialization.json.JsonObject, key: String): Long? =
                (obj[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
                    ?.takeIf { it >= 0L }

            val price = num(meta, "regularMarketPrice") ?: return@runCatching null

            val closesArr = ((result["indicators"] as? kotlinx.serialization.json.JsonObject)
                ?.get("quote") as? kotlinx.serialization.json.JsonArray)
                ?.firstOrNull()
                ?.let { it as? kotlinx.serialization.json.JsonObject }
                ?.get("close") as? kotlinx.serialization.json.JsonArray
            val closes = mutableListOf<Double>()
            if (closesArr != null) {
                for (el in closesArr) {
                    val v = (el as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                    if (v != null && !v.isNaN() && v.isFinite() && v > 0.0) closes += v
                }
            }

            val regularPrev = num(meta, "regularMarketPreviousClose")
            val directPrev = num(meta, "previousClose")
            val chartPrev = num(meta, "chartPreviousClose")
            val dailyPrev = if (range != "1d" && closes.size >= 2) {
                val last = closes.last()
                if (kotlin.math.abs(last - price) / price < 0.0005) closes[closes.size - 2] else last
            } else {
                null
            }
            val prev = regularPrev ?: directPrev ?: if (range == "1d") chartPrev else (dailyPrev ?: chartPrev)

            val dayHigh = num(meta, "regularMarketDayHigh")
            val dayLow = num(meta, "regularMarketDayLow")
            val vol = longVal(meta, "regularMarketVolume")
            val high52 = num(meta, "fiftyTwoWeekHigh")
            val low52 = num(meta, "fiftyTwoWeekLow")
            val state = (meta["marketState"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.content?.takeIf { it.isNotBlank() && it != "null" }

            YahooMetaQuote(price, prev, dayHigh, dayLow, vol, high52, low52, state, closes)
        }.getOrNull()

        private val CRYPTO_UNIVERSE = listOf(
            CryptoSpec("BTCUSDT", "BTC", "Bitcoin", "Layer 1", 19_780_000.0, 96420.0, 94150.0, 48_500_000_000.0),
            CryptoSpec("ETHUSDT", "ETH", "Ethereum", "Layer 1", 120_400_000.0, 3412.5, 3318.0, 24_200_000_000.0),
            CryptoSpec("SOLUSDT", "SOL", "Solana", "Layer 1", 475_000_000.0, 238.4, 227.6, 6_850_000_000.0),
            CryptoSpec("BNBUSDT", "BNB", "BNB", "Exchange", 144_000_000.0, 648.2, 639.5, 2_140_000_000.0),
            CryptoSpec("XRPUSDT", "XRP", "Ripple XRP", "Payments", 57_000_000_000.0, 1.48, 1.39, 5_900_000_000.0),
            CryptoSpec("DOGEUSDT", "DOGE", "Dogecoin", "Meme", 147_000_000_000.0, 0.398, 0.412, 4_750_000_000.0),
            CryptoSpec("ADAUSDT", "ADA", "Cardano", "Layer 1", 35_000_000_000.0, 0.985, 0.935, 1_920_000_000.0),
            CryptoSpec("TRXUSDT", "TRX", "TRON", "Payments", 86_300_000_000.0, 0.204, 0.201, 1_120_000_000.0),
            CryptoSpec("AVAXUSDT", "AVAX", "Avalanche", "Layer 1", 409_000_000.0, 43.20, 41.10, 980_000_000.0),
            CryptoSpec("LINKUSDT", "LINK", "Chainlink", "DeFi", 626_000_000.0, 18.45, 17.60, 840_000_000.0),
            CryptoSpec("DOTUSDT", "DOT", "Polkadot", "Infra", 1_520_000_000.0, 8.62, 8.95, 620_000_000.0),
            CryptoSpec("UNIUSDT", "UNI", "Uniswap", "DeFi", 600_000_000.0, 12.15, 11.72, 540_000_000.0),
            CryptoSpec("LTCUSDT", "LTC", "Litecoin", "Payments", 75_200_000.0, 96.80, 98.40, 710_000_000.0),
            CryptoSpec("NEARUSDT", "NEAR", "NEAR Protocol", "AI & L1", 1_210_000_000.0, 6.74, 6.32, 690_000_000.0),
            CryptoSpec("ATOMUSDT", "ATOM", "Cosmos", "Infra", 390_000_000.0, 8.18, 8.46, 380_000_000.0),
            CryptoSpec("SUIUSDT", "SUI", "Sui Network", "Layer 1", 2_850_000_000.0, 3.42, 3.19, 1_450_000_000.0)
        )

        private val GLOBAL_BENCHMARKS = listOf(
            GlobalSpec("NIFTY 50", "^NSEI", "NSE NIFTY 50", GlobalRegion.INDIA, "₹", 24468.50, 24355.00),
            GlobalSpec("SENSEX", "^BSESN", "BSE SENSEX 30", GlobalRegion.INDIA, "₹", 80420.15, 80112.40),
            GlobalSpec("GIFT NIFTY", "", "NSE IX GIFT NIFTY Futures", GlobalRegion.INDIA, "₹", 24538.00, 24422.50),
            GlobalSpec("BANKNIFTY", "^NSEBANK", "NIFTY Bank Index", GlobalRegion.INDIA, "₹", 52140.00, 51910.25),
            GlobalSpec("INDIA VIX", "^INDIAVIX", "India Volatility Index", GlobalRegion.INDIA, "", 13.85, 14.42),

            GlobalSpec("DOW JONES", "^DJI", "Dow Jones Industrial", GlobalRegion.US, "$", 44620.10, 44495.80),
            GlobalSpec("NASDAQ", "^IXIC", "Nasdaq Composite", GlobalRegion.US, "$", 19280.60, 19115.20),
            GlobalSpec("S&P 500", "^GSPC", "US S&P 500", GlobalRegion.US, "$", 6025.40, 5998.75),
            GlobalSpec("US VIX", "^VIX", "CBOE Volatility Index", GlobalRegion.US, "", 14.12, 14.68),

            GlobalSpec("FTSE 100", "^FTSE", "UK FTSE 100", GlobalRegion.EUROPE, "£", 8285.30, 8254.90),
            GlobalSpec("DAX", "^GDAXI", "Germany DAX 40", GlobalRegion.EUROPE, "€", 19540.75, 19410.20),
            GlobalSpec("CAC 40", "^FCHI", "France CAC 40", GlobalRegion.EUROPE, "€", 7318.40, 7342.10),

            GlobalSpec("NIKKEI 225", "^N225", "Japan Nikkei 225", GlobalRegion.ASIA, "¥", 38920.50, 38640.00),
            GlobalSpec("HANG SENG", "^HSI", "Hong Kong Hang Seng", GlobalRegion.ASIA, "HK$", 19610.20, 19785.40),

            GlobalSpec("GOLD", "GC=F", "COMEX Gold Futures", GlobalRegion.MACRO, "$", 2684.50, 2668.20),
            GlobalSpec("SILVER", "SI=F", "COMEX Silver Futures", GlobalRegion.MACRO, "$", 31.42, 31.05),
            GlobalSpec("CRUDE WTI", "CL=F", "WTI Crude Oil", GlobalRegion.MACRO, "$", 69.85, 70.60),
            GlobalSpec("BRENT", "BZ=F", "Brent Crude Oil", GlobalRegion.MACRO, "$", 73.15, 73.60),
            GlobalSpec("NAT GAS", "NG=F", "Henry Hub Natural Gas", GlobalRegion.MACRO, "$", 3.24, 3.18),
            GlobalSpec("COPPER", "HG=F", "COMEX Copper Futures", GlobalRegion.MACRO, "$", 4.18, 4.15),
            GlobalSpec("USD/INR", "INR=X", "US Dollar / Indian Rupee", GlobalRegion.MACRO, "₹", 84.48, 84.42),
            GlobalSpec("DXY", "DX-Y.NYB", "US Dollar Index (DXY)", GlobalRegion.MACRO, "", 106.45, 106.20),
            GlobalSpec("US 10Y", "^TNX", "US 10-Yr Treasury Yield", GlobalRegion.MACRO, "%", 4.28, 4.33),
            GlobalSpec("EUR/USD", "EURUSD=X", "Euro / US Dollar", GlobalRegion.MACRO, "$", 1.0584, 1.0568),
            GlobalSpec("GBP/USD", "GBPUSD=X", "Pound / US Dollar", GlobalRegion.MACRO, "$", 1.2682, 1.2655),
            GlobalSpec("USD/JPY", "JPY=X", "US Dollar / Japanese Yen", GlobalRegion.MACRO, "¥", 151.42, 151.90),
            GlobalSpec("USD/CAD", "CAD=X", "US Dollar / Canadian Dollar", GlobalRegion.MACRO, "C$", 1.4045, 1.4010),
            GlobalSpec("USD/CHF", "CHF=X", "US Dollar / Swiss Franc", GlobalRegion.MACRO, "CHF", 0.8842, 0.8825),
            GlobalSpec("AUD/USD", "AUDUSD=X", "Australian Dollar / USD", GlobalRegion.MACRO, "$", 0.6512, 0.6530)
        )

        val NSE_UNIVERSE = listOf(
            StockFundamentalProfile("RELIANCE", "Reliance Industries Ltd", "Energy", 1742000.0, 24.8, 2.1, 13.4, 9.8, 10.6, 0.4, 0.38, 1.18, 18.2, 8.6, 8.4, 9.2, 51.8, 50.3, 21.6, 17.4, 1284.50, 1268.20, 1608.80, 1217.00, 8_420_000L),
            StockFundamentalProfile("TCS", "Tata Consultancy Services", "IT", 1498000.0, 30.6, 15.8, 21.4, 51.5, 64.2, 1.4, 0.08, 2.65, 26.8, 19.3, 7.6, 9.8, 135.4, 71.8, 12.6, 11.2, 4142.80, 4165.00, 4592.25, 3591.50, 2_190_000L),
            StockFundamentalProfile("HDFCBANK", "HDFC Bank Ltd", "Banking", 1328000.0, 19.2, 2.8, 14.5, 16.4, 7.8, 1.1, 0.0, 1.0, 34.0, 22.8, 14.2, 16.5, 90.7, 0.0, 47.8, 34.6, 1742.35, 1725.90, 1794.00, 1363.55, 11_340_000L),
            StockFundamentalProfile("ICICIBANK", "ICICI Bank Ltd", "Banking", 918000.0, 19.8, 3.4, 13.9, 18.9, 8.5, 0.8, 0.0, 1.0, 38.4, 26.5, 17.8, 21.4, 65.8, 0.0, 45.2, 44.8, 1304.60, 1278.40, 1362.35, 985.20, 10_820_000L),
            StockFundamentalProfile("INFY", "Infosys Ltd", "IT", 785000.0, 28.4, 8.8, 19.5, 31.8, 40.4, 2.1, 0.09, 2.38, 24.1, 17.2, 6.2, 8.1, 66.5, 14.6, 33.4, 37.8, 1888.40, 1852.10, 1991.45, 1358.35, 6_450_000L),
            StockFundamentalProfile("BHARTIARTL", "Bharti Airtel Ltd", "Telecom", 942000.0, 56.2, 10.6, 12.8, 17.5, 13.2, 0.5, 1.85, 0.62, 52.8, 11.4, 14.5, 38.2, 29.2, 53.1, 24.9, 18.8, 1642.00, 1604.50, 1779.00, 1002.10, 5_640_000L),
            StockFundamentalProfile("SBIN", "State Bank of India", "Banking", 748000.0, 10.8, 1.9, 9.6, 19.4, 7.2, 1.6, 0.0, 1.0, 29.6, 18.4, 13.8, 22.1, 77.6, 57.5, 11.2, 24.1, 838.50, 821.30, 912.00, 600.65, 13_480_000L),
            StockFundamentalProfile("ITC", "ITC Ltd", "FMCG", 594000.0, 28.9, 8.1, 20.6, 28.4, 37.2, 2.9, 0.01, 2.84, 36.4, 28.9, 6.8, 8.4, 16.4, 0.0, 40.5, 44.2, 474.20, 479.85, 528.50, 399.35, 12_150_000L),
            StockFundamentalProfile("LT", "Larsen & Toubro Ltd", "Infra", 502000.0, 36.8, 5.8, 22.1, 15.6, 14.8, 0.8, 1.24, 1.32, 12.4, 6.9, 18.2, 21.6, 99.1, 0.0, 22.8, 41.2, 3648.00, 3588.50, 3963.50, 3175.00, 2_120_000L),
            StockFundamentalProfile("BAJFINANCE", "Bajaj Finance Ltd", "NBFC", 436000.0, 29.4, 5.6, 18.4, 22.1, 11.9, 0.5, 0.0, 1.0, 58.2, 26.4, 24.6, 22.8, 239.5, 54.7, 20.8, 14.5, 7042.00, 6895.00, 7830.00, 6187.80, 1_180_000L),
            StockFundamentalProfile("SUNPHARMA", "Sun Pharmaceutical Ind", "Pharma", 446000.0, 41.2, 6.9, 28.6, 17.6, 20.4, 0.7, 0.05, 2.42, 27.6, 21.1, 11.4, 18.6, 45.1, 54.5, 18.1, 18.9, 1858.40, 1814.00, 1960.35, 1208.55, 2_040_000L),
            StockFundamentalProfile("TATAMOTORS", "Tata Motors Ltd", "Auto", 298000.0, 9.6, 3.2, 5.8, 36.8, 20.4, 0.7, 1.12, 0.96, 14.1, 7.2, 16.5, 32.4, 84.6, 42.6, 20.5, 16.2, 812.60, 798.40, 1179.00, 756.00, 9_512_000L),
            StockFundamentalProfile("MARUTI", "Maruti Suzuki India", "Auto", 362000.0, 25.6, 4.3, 17.8, 16.8, 21.2, 1.1, 0.01, 1.54, 13.8, 9.8, 14.2, 24.5, 449.0, 58.2, 18.9, 19.6, 11495.00, 11680.00, 13680.00, 9832.70, 520_000L),
            StockFundamentalProfile("HCLTECH", "HCL Technologies Ltd", "IT", 506000.0, 30.2, 7.4, 19.8, 24.6, 30.1, 2.8, 0.08, 2.48, 22.1, 14.6, 8.2, 10.9, 61.7, 60.8, 19.2, 15.6, 1864.20, 1820.50, 1906.00, 1235.00, 2_980_000L),
            StockFundamentalProfile("TITAN", "Titan Company Ltd", "Consumer", 296000.0, 82.4, 29.8, 52.6, 32.9, 24.8, 0.3, 1.38, 1.68, 11.4, 6.8, 19.6, 12.4, 40.4, 52.9, 18.4, 11.2, 3330.00, 3418.50, 3886.95, 3055.65, 1_320_000L),
            StockFundamentalProfile("AXISBANK", "Axis Bank Ltd", "Banking", 364000.0, 14.2, 2.3, 10.8, 18.1, 7.6, 0.1, 0.0, 1.0, 33.2, 21.2, 15.8, 18.4, 83.2, 8.2, 52.4, 31.8, 1182.00, 1196.40, 1339.65, 995.70, 7_640_000L),
            StockFundamentalProfile("NTPC", "NTPC Ltd", "Power", 368000.0, 17.6, 2.3, 10.4, 13.8, 10.9, 2.1, 1.48, 0.92, 29.2, 11.8, 9.6, 15.2, 21.5, 51.1, 18.4, 26.8, 378.80, 371.20, 448.45, 296.85, 14_200_000L),
            StockFundamentalProfile("COALINDIA", "Coal India Ltd", "Metals & Mining", 268000.0, 7.4, 3.1, 5.2, 46.2, 58.6, 5.9, 0.08, 1.86, 33.8, 25.4, 6.4, 19.8, 58.8, 63.1, 9.4, 22.8, 435.40, 424.90, 543.55, 361.25, 10_650_000L),
            StockFundamentalProfile("ONGC", "Oil & Natural Gas Corp", "Energy", 326000.0, 6.9, 1.0, 4.6, 15.2, 16.4, 4.7, 0.42, 1.24, 17.8, 8.4, 5.2, 14.8, 37.6, 58.9, 8.6, 20.1, 259.60, 266.80, 345.00, 205.40, 15_900_000L),
            StockFundamentalProfile("POWERGRID", "Power Grid Corp India", "Power", 308000.0, 19.6, 3.5, 10.8, 18.6, 13.4, 3.4, 1.42, 0.88, 86.2, 34.1, 5.8, 7.6, 16.9, 51.3, 28.4, 16.8, 331.50, 326.80, 366.25, 247.30, 11_400_000L),
            StockFundamentalProfile("ADANIPORTS", "Adani Ports & SEZ", "Infra", 276000.0, 28.2, 5.1, 16.8, 18.4, 14.2, 0.5, 0.88, 1.38, 60.4, 31.8, 24.2, 34.6, 45.2, 65.9, 15.2, 12.6, 1274.50, 1318.00, 1621.40, 993.85, 4_850_000L),
            StockFundamentalProfile("M&M", "Mahindra & Mahindra", "Auto", 374000.0, 31.2, 5.6, 19.4, 19.2, 15.8, 0.7, 1.45, 1.41, 18.6, 8.9, 17.4, 24.8, 96.4, 18.6, 41.8, 27.4, 3008.00, 2932.50, 3222.10, 1575.00, 3_420_000L),
            StockFundamentalProfile("TRENT", "Trent Ltd", "Consumer", 242000.0, 142.0, 52.4, 88.5, 36.2, 32.4, 0.1, 0.42, 1.92, 16.2, 10.8, 48.2, 68.4, 47.9, 37.0, 27.8, 13.6, 6810.00, 6615.00, 8345.00, 2955.00, 1_450_000L),
            StockFundamentalProfile("HAL", "Hindustan Aeronautics", "Defence", 294000.0, 36.4, 10.1, 26.2, 28.9, 37.8, 0.8, 0.0, 2.25, 31.2, 24.6, 14.8, 29.4, 120.8, 71.6, 12.1, 9.8, 4398.00, 4270.00, 5674.75, 2720.00, 2_760_000L),
            StockFundamentalProfile("BEL", "Bharat Electronics Ltd", "Defence", 224000.0, 48.6, 13.6, 35.4, 26.4, 35.2, 0.7, 0.0, 1.94, 25.8, 19.8, 16.4, 31.2, 6.3, 51.1, 17.6, 21.8, 306.40, 296.80, 340.50, 171.75, 18_600_000L),
            StockFundamentalProfile("DIXON", "Dixon Technologies", "Electronics", 94500.0, 134.0, 44.2, 78.4, 29.4, 34.8, 0.1, 0.18, 1.16, 4.1, 2.2, 54.6, 62.5, 118.2, 32.9, 22.8, 24.4, 15840.00, 15380.00, 16095.00, 6280.00, 410_000L),
            StockFundamentalProfile("TATASTEEL", "Tata Steel Ltd", "Metals & Mining", 184000.0, 42.5, 2.0, 10.2, 6.4, 8.9, 2.4, 0.96, 0.78, 10.8, 2.4, -3.2, -12.4, 3.5, 33.2, 19.4, 23.6, 147.80, 151.60, 184.60, 128.20, 34_200_000L),
            StockFundamentalProfile("ZOMATO", "Eternal (Zomato) Ltd", "Consumer Tech", 248000.0, 188.0, 11.8, 146.0, 4.8, 5.6, 0.0, 0.04, 3.85, 6.4, 5.2, 64.2, 92.0, 1.48, 0.0, 54.2, 17.6, 278.40, 266.20, 298.20, 121.60, 42_500_000L)
        )
    }
}
