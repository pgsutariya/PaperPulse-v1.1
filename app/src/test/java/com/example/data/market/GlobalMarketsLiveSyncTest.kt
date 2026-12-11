package com.example.data.market

import com.example.data.feed.SimulatedFeed
import com.example.data.feed.live.BrokerFeedSettings
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SegmentFeedConfig
import com.example.data.feed.live.SegmentFeedStatus
import com.example.data.repository.MarketDataRepository
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class GlobalMarketsLiveSyncTest {

    @Test
    fun parseYahooChartMeta_resolvesOneDayPreviousCloseAcrossOneDayAndMultiDayRanges() {
        // 1d chart response: uses regularMarketPreviousClose (or chartPreviousClose when absent).
        val oneDayJson = """
            {
              "chart": {
                "result": [{
                  "meta": {
                    "regularMarketPrice": 24820.50,
                    "regularMarketPreviousClose": 24710.25,
                    "chartPreviousClose": 24710.25,
                    "regularMarketDayHigh": 24860.0,
                    "regularMarketDayLow": 24680.0,
                    "marketState": "REGULAR"
                  },
                  "indicators": { "quote": [{ "close": [24750.0, 24820.50] }] }
                }]
              }
            }
        """.trimIndent()
        val parsed1d = MarketIntelligenceRepository.parseYahooChartMeta(oneDayJson, range = "1d")
        assertNotNull(parsed1d)
        assertEquals(24_820.50, parsed1d!!.price, 1e-6)
        assertEquals(24_710.25, parsed1d.previousClose!!, 1e-6)

        // 5d fallback response where Yahoo omits regularMarketPreviousClose and chartPreviousClose
        // is the close 5 trading days ago: must use the penultimate daily close (yesterday), NOT 5d ago!
        val fiveDayJson = """
            {
              "chart": {
                "result": [{
                  "meta": {
                    "regularMarketPrice": 24820.50,
                    "chartPreviousClose": 24100.00,
                    "marketState": "CLOSED"
                  },
                  "indicators": {
                    "quote": [{
                      "close": [24300.0, 24500.0, 24650.0, 24710.25, 24820.50]
                    }]
                  }
                }]
              }
            }
        """.trimIndent()
        val parsed5d = MarketIntelligenceRepository.parseYahooChartMeta(fiveDayJson, range = "5d")
        assertNotNull(parsed5d)
        assertEquals(24_820.50, parsed5d!!.price, 1e-6)
        assertEquals(
            "Multi-day range must pick yesterday's close (24710.25), not 5-day-old chartPreviousClose (24100.0)",
            24_710.25,
            parsed5d.previousClose!!,
            1e-6
        )
    }

    @Test
    fun mergeWatchlistInstruments_syncsLiveSpotIndicesIntoGlobalMarketsAndProtectsAgainstStaleSeed() {
        val fakeMarketRepo = FakeMarketDataRepository(
            liveSymbols = mutableSetOf("NIFTY", "SENSEX", "BANKNIFTY", "USDINR")
        )
        val repo = MarketIntelligenceRepository(OkHttpClient(), fakeMarketRepo)

        val liveInstruments = listOf(
            instrument("NIFTY", MarketSegment.NSE, "24912.35", "24780.10"),
            instrument("SENSEX", MarketSegment.BSE, "81642.80", "81210.45"),
            instrument("BANKNIFTY", MarketSegment.NSE, "53120.40", "52800.00"),
            instrument("USDINR", MarketSegment.FOREX, "84.72", "84.60")
        )

        repo.mergeWatchlistInstruments(liveInstruments)
        val synced = repo.globalMarkets.value.associateBy { it.symbol }

        val nifty = synced.getValue("NIFTY 50")
        assertEquals(24_912.35, nifty.price, 1e-6)
        assertEquals(24_780.10, nifty.previousClose, 1e-6)
        assertTrue(nifty.isLive)

        val sensex = synced.getValue("SENSEX")
        assertEquals(81_642.80, sensex.price, 1e-6)
        assertEquals(81_210.45, sensex.previousClose, 1e-6)
        assertTrue(sensex.isLive)

        val bankNifty = synced.getValue("BANKNIFTY")
        assertEquals(53_120.40, bankNifty.price, 1e-6)
        assertEquals(52_800.00, bankNifty.previousClose, 1e-6)
        assertTrue(bankNifty.isLive)

        val usdInr = synced.getValue("USD/INR")
        assertEquals(84.72, usdInr.price, 1e-6)
        assertEquals(84.60, usdInr.previousClose, 1e-6)
        assertTrue(usdInr.isLive)

        // Synthetic GIFT NIFTY stays synchronized with live NIFTY 50 basis (1.0028).
        val gift = synced.getValue("GIFT NIFTY")
        assertEquals(24_912.35 * 1.0028, gift.price, 1e-4)
        assertEquals(24_780.10 * 1.0028, gift.previousClose, 1e-4)
        assertTrue(gift.isLive)

        // If an unanchored static seed NIFTY arrives later (hasLiveQuote == false), it MUST NOT
        // overwrite the live Global Markets quote.
        fakeMarketRepo.liveSymbols.remove("NIFTY")
        repo.mergeWatchlistInstruments(
            listOf(instrument("NIFTY", MarketSegment.NSE, "24000.00", "23900.00"))
        )
        val afterStaleAttempt = repo.globalMarkets.value.first { it.symbol == "NIFTY 50" }
        assertEquals(24_912.35, afterStaleAttempt.price, 1e-6)
        assertEquals(24_780.10, afterStaleAttempt.previousClose, 1e-6)
    }

    @Test
    fun simulatedFeed_identifiesAllSpotIndexBenchmarksToPreventRandomDrift() {
        val expectedSpotBenchmarks = listOf(
            "NIFTY", "NIFTY 50", "BANKNIFTY", "NIFTY BANK", "FINNIFTY", "SENSEX", "MIDCPNIFTY"
        )
        for (sym in expectedSpotBenchmarks) {
            assertTrue("Expected $sym to be pinned as a spot index benchmark", SimulatedFeed.isSpotIndexBenchmark(sym))
        }
        assertFalse(SimulatedFeed.isSpotIndexBenchmark("RELIANCE"))
        assertFalse(SimulatedFeed.isSpotIndexBenchmark("BTCUSDT"))
    }

    private fun instrument(
        symbol: String,
        segment: MarketSegment,
        ltp: String,
        prevClose: String
    ) = Instrument(
        symbol = symbol,
        displayName = symbol,
        segment = segment,
        type = InstrumentType.STOCK,
        lotSize = 1,
        tickSize = BigDecimal("0.05"),
        ltp = BigDecimal(ltp),
        previousClose = BigDecimal(prevClose),
        dayHigh = BigDecimal(ltp),
        dayLow = BigDecimal(prevClose),
        volume = 1_000_000L
    )

    private class FakeMarketDataRepository(
        val liveSymbols: MutableSet<String> = mutableSetOf()
    ) : MarketDataRepository {
        override val instruments: Flow<List<Instrument>> = emptyFlow()
        override val ticks: Flow<PriceTick> = emptyFlow()
        override val connectionState: StateFlow<FeedConnectionState> =
            MutableStateFlow(FeedConnectionState.Connected(FeedSourceType.SIMULATED, "test"))
        override val segmentConfigs: StateFlow<Map<MarketSegment, SegmentFeedConfig>> = MutableStateFlow(emptyMap())
        override val activeFeedType: StateFlow<FeedType> = MutableStateFlow(FeedType.SIMULATED)
        override val liveConnectionStatus: StateFlow<LiveConnectionStatus> =
            MutableStateFlow(LiveConnectionStatus.CONNECTED)
        override val liveStatusMessage: StateFlow<String> = MutableStateFlow("OK")
        override val segmentStatuses: StateFlow<Map<MarketSegment, SegmentFeedStatus>> = MutableStateFlow(emptyMap())
        override val riskControlsSuspended: StateFlow<Boolean> = MutableStateFlow(false)
        override val suspendedSegments: StateFlow<Set<MarketSegment>> = MutableStateFlow(emptySet())
        override val suspendedBannerMessage: StateFlow<String> = MutableStateFlow("")
        override val brokerSettings: StateFlow<BrokerFeedSettings> = MutableStateFlow(BrokerFeedSettings())

        override fun observeInstrument(symbol: String): Flow<Instrument?> = emptyFlow()
        override fun observeFeedStatus(): Flow<Map<FeedType, LiveConnectionStatus>> = emptyFlow()
        override fun setFeedForSegment(segment: MarketSegment, feedType: FeedType) = Unit
        override fun enableFeed(feedType: FeedType) = Unit
        override fun disableFeed(feedType: FeedType) = Unit
        override suspend fun ensureSeeded() = Unit
        override suspend fun setActiveFeed(feedType: FeedType) = Unit
        override suspend fun enableLiveForAllSupportedSegments() = Unit
        override suspend fun updateBrokerSettings(settings: BrokerFeedSettings) = Unit
        override suspend fun reconnectActiveFeed() = Unit
        override suspend fun reconnectSegment(segment: MarketSegment) = Unit
        override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) = Unit

        override fun hasLiveQuote(symbol: String): Boolean =
            symbol.trim().uppercase() in liveSymbols
    }
}
