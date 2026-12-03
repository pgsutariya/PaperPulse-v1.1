package com.example.data.depth

import com.example.data.feed.live.BrokerFeedSettings
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.ForexPriceFeed
import com.example.data.feed.live.UsStocksPriceFeed
import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthLevel
import com.example.domain.depth.DepthSnapshot
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class ExtendedFeedsAndDepthTest {

    private fun sampleInstrument(
        symbol: String,
        segment: MarketSegment,
        tickSize: String = "0.01",
        ltp: String = "100.00"
    ): Instrument = Instrument(
        symbol = symbol,
        displayName = symbol,
        segment = segment,
        type = InstrumentType.STOCK,
        lotSize = 1,
        tickSize = BigDecimal(tickSize),
        ltp = BigDecimal(ltp),
        previousClose = BigDecimal(ltp),
        dayHigh = BigDecimal(ltp),
        dayLow = BigDecimal(ltp),
        volume = 1_000L
    )

    @Test
    fun marketSegments_andDefaultConfigs_coverAllSixSegmentsConcurrently() {
        val segments = MarketSegment.entries.toSet()
        assertTrue(MarketSegment.US_STOCK in segments)
        assertTrue(MarketSegment.FOREX in segments)
        assertEquals(6, segments.size)

        val defaults = BrokerFeedSettings.defaultSegmentConfigs(hasAngelOneCreds = true)
        assertEquals(FeedType.ANGEL_ONE_LIVE, defaults[MarketSegment.NSE]?.feedType)
        assertEquals(FeedType.ANGEL_ONE_LIVE, defaults[MarketSegment.BSE]?.feedType)
        assertEquals(FeedType.ANGEL_ONE_LIVE, defaults[MarketSegment.MCX]?.feedType)
        assertEquals(FeedType.BINANCE_LIVE, defaults[MarketSegment.CRYPTO]?.feedType)
        assertEquals(FeedType.US_STOCKS_LIVE, defaults[MarketSegment.US_STOCK]?.feedType)
        assertEquals(FeedType.FOREX_LIVE, defaults[MarketSegment.FOREX]?.feedType)
        assertTrue(defaults.values.all { it.isEnabled })

        assertTrue(FeedType.US_STOCKS_LIVE.supportsSegment(MarketSegment.US_STOCK))
        assertFalse(FeedType.US_STOCKS_LIVE.supportsSegment(MarketSegment.NSE))
        assertTrue(FeedType.FOREX_LIVE.supportsSegment(MarketSegment.FOREX))
        assertFalse(FeedType.FOREX_LIVE.supportsSegment(MarketSegment.CRYPTO))
    }

    @Test
    fun depthCapability_flagsAreTruthfulAcrossAllFeeds() {
        assertEquals(DepthCapability.L2, FeedType.BINANCE_LIVE.defaultDepthCapability)
        assertTrue(DepthCapability.L2.supportsDom)

        assertEquals(DepthCapability.L1_ONLY, FeedType.ANGEL_ONE_LIVE.defaultDepthCapability)
        assertFalse(DepthCapability.L1_ONLY.supportsDom)

        assertEquals(DepthCapability.NONE, FeedType.US_STOCKS_LIVE.defaultDepthCapability)
        assertTrue(FeedType.US_STOCKS_LIVE.isDelayedByDefault)

        assertEquals(DepthCapability.NONE, FeedType.FOREX_LIVE.defaultDepthCapability)
        assertTrue(FeedType.FOREX_LIVE.isDelayedByDefault)

        assertEquals(DepthCapability.NONE, FeedType.SIMULATED.defaultDepthCapability)
    }

    @Test
    fun binanceDepthClient_buildsStreamPathAndParsesDepth20Payload() {
        val path = BinanceDepthStreamClient.buildDepthStreamPath(listOf("BTCUSDT", "ETHUSDT", "BTCUSDT-PERP"))
        assertEquals("btcusdt@depth20@100ms/ethusdt@depth20@100ms", path)

        val payload = """
            {
              "stream": "btcusdt@depth20@100ms",
              "data": {
                "lastUpdateId": 987654321,
                "bids": [
                  ["91000.00", "0.750"],
                  ["91002.50", "1.250"]
                ],
                "asks": [
                  ["91005.00", "0.500"],
                  ["91003.00", "2.000"]
                ]
              }
            }
        """.trimIndent()

        val snapshot = BinanceDepthStreamClient.parseDepth20Json(payload, timestampMillis = 1_731_200_000_000L)
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("BTCUSDT", snapshot.instrumentId)
        assertEquals(987654321L, snapshot.lastUpdateId)
        assertEquals(DepthCapability.L2, snapshot.capability)

        // Bids sorted highest-first, asks sorted lowest-first
        assertEquals(BigDecimal("91002.50"), snapshot.bestBid?.price)
        assertEquals(BigDecimal("91003.00"), snapshot.bestAsk?.price)
        assertEquals(BigDecimal("0.50"), snapshot.spread)
        assertEquals(BigDecimal("2.000"), snapshot.totalBidQuantity)
        assertEquals(BigDecimal("2.500"), snapshot.totalAskQuantity)
    }

    @Test
    fun marketDepthRepository_emitsDepthForMatchingInstrumentAndTracksCapabilities() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val client = BinanceDepthStreamClient(OkHttpClient(), scope)
            val repo = MarketDepthRepositoryImpl(client, scope)

            assertEquals(DepthCapability.L2, repo.capabilityFor(MarketSegment.CRYPTO))
            assertEquals(DepthCapability.L1_ONLY, repo.capabilityFor(MarketSegment.NSE))
            assertEquals(DepthCapability.L1_ONLY, repo.capabilityFor(MarketSegment.MCX))
            assertEquals(DepthCapability.NONE, repo.capabilityFor(MarketSegment.US_STOCK))
            assertEquals(DepthCapability.NONE, repo.capabilityFor(MarketSegment.FOREX))

            val snap = DepthSnapshot(
                instrumentId = "BTCUSDT",
                bids = listOf(DepthLevel(BigDecimal("91200.00"), BigDecimal("1.5"))),
                asks = listOf(DepthLevel(BigDecimal("91201.00"), BigDecimal("2.0"))),
                lastUpdateId = 42L,
                timestampMillis = 1_731_200_000_000L
            )
            repo.publishSnapshot(snap)

            val received = repo.depthFor("btcusdt-perp").first()
            assertEquals("BTCUSDT", received.instrumentId)
            assertEquals(BigDecimal("1.00"), received.spread)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun usStocksAndForexFeeds_parsePublicQuotesAndNeverFabricateInvalidPayloads() {
        val aapl = sampleInstrument("AAPL", MarketSegment.US_STOCK, tickSize = "0.01", ltp = "220.00")
        val usJson = """
            {
              "chart": {
                "result": [
                  {
                    "meta": {
                      "regularMarketPrice": 229.14,
                      "chartPreviousClose": 226.80,
                      "regularMarketDayHigh": 230.05,
                      "regularMarketDayLow": 227.10,
                      "regularMarketVolume": 45123000,
                      "regularMarketTime": 1731200000
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val usTick = UsStocksPriceFeed.parseYahooChartResponse(usJson, aapl)
        assertNotNull(usTick)
        assertEquals(BigDecimal("229.14"), usTick!!.ltp)
        assertEquals(BigDecimal("226.80"), usTick.previousClose)
        assertEquals(45_123_000L, usTick.volume)
        assertNull("Malformed payload must never fabricate ticks", UsStocksPriceFeed.parseYahooChartResponse("{}", aapl))

        val eurUsd = sampleInstrument("EURUSD", MarketSegment.FOREX, tickSize = "0.0001", ltp = "1.0550")
        assertEquals("EURUSD=X", ForexPriceFeed.toVendorFxTicker("EUR/USD"))
        assertEquals("GC=F", ForexPriceFeed.toVendorFxTicker("XAUUSD"))
        val fxJson = """
            {
              "chart": {
                "result": [
                  {
                    "meta": {
                      "regularMarketPrice": 1.0592,
                      "previousClose": 1.0568,
                      "regularMarketTime": 1731200100
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val fxTick = ForexPriceFeed.parseForexChartResponse(fxJson, eurUsd)
        assertNotNull(fxTick)
        assertEquals(BigDecimal("1.0592"), fxTick!!.ltp)
        assertNull("Zero or missing FX price must return null", ForexPriceFeed.parseForexChartResponse("""{"chart":{"result":[{"meta":{"regularMarketPrice":0}}]}}""", eurUsd))
    }
}
