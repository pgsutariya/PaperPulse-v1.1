package com.example

import com.example.data.cache.CacheUpdateResult
import com.example.data.cache.ExchangeTokenKey
import com.example.data.cache.LivePriceCache
import com.example.data.cache.PriceFreshness
import com.example.data.feed.live.AngelOnePriceFeed
import com.example.data.signal.CandleAggregator
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import com.example.domain.signal.Candle
import com.example.domain.signal.CandleValidation
import com.example.domain.signal.TickRejectionReason
import com.example.domain.signal.TickValidationResult
import com.example.domain.signal.Timeframe
import android.app.Application
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LivePriceCacheAndCandleBuilderTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    /** Tuesday 29 Dec 2026 10:30:00 IST — open NSE/BSE/MCX session. */
    private val openNseMillis: Long = ZonedDateTime.of(2026, 12, 29, 10, 30, 0, 0, ist).toInstant().toEpochMilli()

    /** Tuesday 29 Dec 2026 16:00:00 IST — after NSE/BSE close. */
    private val closedNseMillis: Long = ZonedDateTime.of(2026, 12, 29, 16, 0, 0, 0, ist).toInstant().toEpochMilli()

    @Test
    fun `stale price older than 5s during market hours is STALE and never actionable`() {
        val cache = LivePriceCache()
        val key = ExchangeTokenKey.of("NSE", "99926000")

        val res = cache.putTick(
            key = key,
            symbol = "NIFTY",
            ltp = BigDecimal("25328.20"),
            exchangeTimestampMillis = openNseMillis - 6_000L,
            receiveTimeMillis = openNseMillis - 6_000L
        )
        assertTrue(res is CacheUpdateResult.Accepted)

        assertEquals(
            PriceFreshness.STALE,
            cache.freshnessForSymbol("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis)
        )
        assertFalse(
            cache.isPriceActionable("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis)
        )

        // Fresh tick within 5s restores LIVE & actionable
        cache.putTick(
            key = key,
            symbol = "NIFTY",
            ltp = BigDecimal("25330.00"),
            exchangeTimestampMillis = openNseMillis - 1_000L,
            receiveTimeMillis = openNseMillis - 500L
        )
        assertEquals(
            PriceFreshness.LIVE,
            cache.freshnessForSymbol("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis)
        )
        assertTrue(
            cache.isPriceActionable("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis)
        )
    }

    @Test
    fun `reloaded disk price after restart counts as STALE until a fresh tick arrives`() {
        val cache = LivePriceCache()
        val key = ExchangeTokenKey.forSymbol(MarketSegment.NSE, "NIFTY")

        cache.seedReloadedFromDisk(
            key = key,
            symbol = "NIFTY",
            ltp = BigDecimal("25300.00"),
            lastKnownExchangeTs = openNseMillis - 1_000L
        )

        assertEquals(
            PriceFreshness.STALE,
            cache.freshnessForSymbol("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis)
        )
        assertFalse(cache.isPriceActionable("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis))

        // First fresh tick after restart clears reloaded flag
        val updated = cache.putTick(
            key = key,
            symbol = "NIFTY",
            ltp = BigDecimal("25312.50"),
            exchangeTimestampMillis = openNseMillis - 500L,
            receiveTimeMillis = openNseMillis
        )
        assertTrue(updated is CacheUpdateResult.Accepted)
        assertEquals(
            PriceFreshness.LIVE,
            cache.freshnessForSymbol("NIFTY", MarketSegment.NSE, nowMillis = openNseMillis)
        )
    }

    @Test
    fun `after market close last price is labelled CLOSED`() {
        val cache = LivePriceCache()
        val key = ExchangeTokenKey.of("NSE", "99926000")
        cache.putTick(
            key = key,
            symbol = "NIFTY",
            ltp = BigDecimal("25328.20"),
            exchangeTimestampMillis = closedNseMillis - 30 * 60_000L,
            receiveTimeMillis = closedNseMillis - 30 * 60_000L
        )

        val freshness = cache.freshnessForSymbol("NIFTY", MarketSegment.NSE, nowMillis = closedNseMillis)
        assertEquals(PriceFreshness.CLOSED, freshness)
        assertFalse(freshness.isActionable)
    }

    @Test
    fun `out-of-order older ticks are ignored and never overwrite cached price`() {
        val cache = LivePriceCache()
        val key = ExchangeTokenKey.of("NSE", "2885")

        val newer = cache.putTick(
            key = key,
            symbol = "RELIANCE",
            ltp = BigDecimal("1295.00"),
            exchangeTimestampMillis = openNseMillis,
            receiveTimeMillis = openNseMillis
        )
        assertTrue(newer is CacheUpdateResult.Accepted)

        val older = cache.putTick(
            key = key,
            symbol = "RELIANCE",
            ltp = BigDecimal("1200.00"),
            exchangeTimestampMillis = openNseMillis - 2_000L,
            receiveTimeMillis = openNseMillis + 100L
        )
        assertTrue(older is CacheUpdateResult.IgnoredOutOfOrder)
        assertEquals(BigDecimal("1295.00"), cache.get("NSE", "2885")?.ltp)
        assertEquals(1L, cache.outOfOrderIgnoredCount)
    }

    @Test
    fun `buildUnsubscriptionPayload uses action 0 for SmartAPI WS V2`() {
        val payload = AngelOnePriceFeed.buildUnsubscriptionPayload(
            listOf(AngelOnePriceFeed.SmartApiTokenMapping("NIFTY", 1, "99926000")),
            mode = 1
        )
        val json = JSONObject(payload)
        assertEquals(0, json.getInt("action"))
        assertEquals(1, json.getJSONObject("params").getInt("mode"))
    }

    @Test
    fun `parseSmartApiBinaryPacket converts paise to rupees and rejects invalid exchangeType or missing ts`() {
        fun packet(exchangeType: Int, token: String, exchangeTs: Long, ltpPaise: Long): ByteArray {
            val buf = ByteBuffer.allocate(51).order(ByteOrder.LITTLE_ENDIAN)
            buf.put(1.toByte()) // mode LTP
            buf.put(exchangeType.toByte())
            val tokBytes = ByteArray(25)
            val raw = token.toByteArray(Charsets.US_ASCII)
            System.arraycopy(raw, 0, tokBytes, 0, raw.size.coerceAtMost(24))
            buf.put(tokBytes)
            buf.putLong(1L) // sequence
            buf.putLong(exchangeTs)
            buf.putLong(ltpPaise)
            return buf.array()
        }

        val valid = AngelOnePriceFeed.parseSmartApiBinaryPacket(
            packet(exchangeType = 1, token = "99926000", exchangeTs = openNseMillis, ltpPaise = 2_532_820L)
        )
        assertNotNull(valid)
        assertEquals(BigDecimal("25328.20"), valid!!.ltp)
        assertEquals(openNseMillis, valid.timestampMillis)

        // Missing/zero exchange timestamp must be rejected (no local clock fallback)
        assertNull(
            AngelOnePriceFeed.parseSmartApiBinaryPacket(
                packet(exchangeType = 1, token = "99926000", exchangeTs = 0L, ltpPaise = 2_532_820L)
            )
        )

        // Invalid exchangeType outside 1..5 must be rejected
        assertNull(
            AngelOnePriceFeed.parseSmartApiBinaryPacket(
                packet(exchangeType = 9, token = "99926000", exchangeTs = openNseMillis, ltpPaise = 2_532_820L)
            )
        )
    }

    @Test
    fun `brief intra-bar target touch is captured in candle high without throttling`() {
        val agg = CandleAggregator()
        agg.registerSegment("NIFTY", MarketSegment.NSE)

        val t0 = ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, ist).toInstant().toEpochMilli()
        agg.onTick(PriceTick("NIFTY", BigDecimal("25300.00"), t0 + 100L, exchange = "NSE", token = "99926000"))
        // Brief spike touch 50ms later that a 350ms/500ms throttle would drop
        agg.onTick(PriceTick("NIFTY", BigDecimal("25420.50"), t0 + 150L, exchange = "NSE", token = "99926000"))
        agg.onTick(PriceTick("NIFTY", BigDecimal("25310.00"), t0 + 200L, exchange = "NSE", token = "99926000"))

        val activeM5 = agg.getCandles("NIFTY", includeInProgress = true)[Timeframe.M5]!!.single()
        assertEquals(25420.50, activeM5.high, 0.01)
        assertEquals(25300.00, activeM5.low, 0.01)
        assertEquals(25310.00, activeM5.close, 0.01)
    }

    @Test
    fun `CandleAggregator rejects missing ts, pre-open, closing auction, post-close, and cross-token ticks and logs them`() {
        val agg = CandleAggregator()
        agg.registerSegment("RELIANCE", MarketSegment.NSE)
        agg.registerInstrumentType("RELIANCE", InstrumentType.STOCK)
        agg.registerExchangeToken("RELIANCE", "NSE", "2885")

        val preOpen = ZonedDateTime.of(2026, 12, 29, 9, 8, 0, 0, ist).toInstant().toEpochMilli()
        val casWindow = ZonedDateTime.of(2026, 12, 29, 15, 35, 0, 0, ist).toInstant().toEpochMilli()
        val postClose = ZonedDateTime.of(2026, 12, 29, 16, 10, 0, 0, ist).toInstant().toEpochMilli()

        assertTrue(agg.onTick(PriceTick("RELIANCE", BigDecimal("1290.00"), 0L, exchange = "NSE", token = "2885")).isEmpty())
        assertTrue(agg.onTick(PriceTick("RELIANCE", BigDecimal("1290.00"), preOpen, exchange = "NSE", token = "2885")).isEmpty())
        assertTrue(agg.onTick(PriceTick("RELIANCE", BigDecimal("1290.00"), casWindow, exchange = "NSE", token = "2885")).isEmpty())
        assertTrue(agg.onTick(PriceTick("RELIANCE", BigDecimal("1290.00"), postClose, exchange = "NSE", token = "2885")).isEmpty())
        // Cross-token mismatch (wrong token for same symbol)
        assertTrue(agg.onTick(PriceTick("RELIANCE", BigDecimal("1290.00"), openNseMillis, exchange = "NSE", token = "99999")).isEmpty())

        assertTrue(agg.getCandles("RELIANCE", includeInProgress = true)[Timeframe.M5].orEmpty().isEmpty())
        assertTrue(agg.rejectedTickCount >= 5L)
        assertTrue(agg.recentRejectionLogs().any { it.contains(TickRejectionReason.MISSING_EXCHANGE_TIMESTAMP.name) })
        assertTrue(agg.recentRejectionLogs().any { it.contains(TickRejectionReason.INVALID_EXCHANGE_OR_TOKEN.name) })
        assertTrue(agg.recentRejectionLogs().any { it.contains(TickRejectionReason.CLOSING_AUCTION_WINDOW.name) })
    }

    @Test
    fun `CandleAggregator preserves genuine large price move without clipping`() {
        val agg = CandleAggregator()
        agg.registerSegment("NIFTY", MarketSegment.NSE)
        val t0 = ZonedDateTime.of(2026, 12, 29, 9, 20, 0, 0, ist).toInstant().toEpochMilli()

        agg.onTick(PriceTick("NIFTY", BigDecimal("25400.00"), t0 + 1_000L, exchange = "NSE", token = "99926000"))
        agg.onTick(PriceTick("NIFTY", BigDecimal("24600.00"), t0 + 10_000L, exchange = "NSE", token = "99926000"))

        val bar = agg.getCandles("NIFTY", includeInProgress = true)[Timeframe.M5]!!.single()
        assertEquals(25400.0, bar.high, 0.01)
        assertEquals(24600.0, bar.low, 0.01)
        assertEquals(0L, agg.rejectedTickCount)
    }

    @Test
    fun `volume delta is isolated by exchange and token`() {
        val agg = CandleAggregator()
        agg.registerSegment("NIFTY", MarketSegment.NSE)
        val t0 = ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, ist).toInstant().toEpochMilli()

        // First tick establishes baseline cumulative volume for NSE:99926000
        agg.onTick(PriceTick("NIFTY", BigDecimal("25300.00"), t0 + 1_000L, volume = 10_000L, exchange = "NSE", token = "99926000"))
        // Different token NFO:54321 must NOT corrupt NSE:99926000 volume baseline
        agg.onTick(PriceTick("NIFTY_FUT", BigDecimal("25340.00"), t0 + 2_000L, volume = 900_000L, exchange = "NFO", token = "54321"))
        agg.onTick(PriceTick("NIFTY", BigDecimal("25305.00"), t0 + 3_000L, volume = 10_250L, exchange = "NSE", token = "99926000"))

        val bar = agg.getCandles("NIFTY", includeInProgress = true)[Timeframe.M5]!!.single()
        assertEquals(250.0, bar.volume, 0.01)
    }

    @Test
    fun `seedHistory merges duplicates and out-of-order bars cleanly without dropping valid history`() {
        val agg = CandleAggregator()
        agg.registerSegment("NIFTY", MarketSegment.NSE)

        val b1 = ZonedDateTime.of(2026, 12, 29, 9, 15, 0, 0, ist).toInstant()
        val b2 = ZonedDateTime.of(2026, 12, 29, 9, 20, 0, 0, ist).toInstant()
        val b3 = ZonedDateTime.of(2026, 12, 29, 9, 25, 0, 0, ist).toInstant()

        // Initial seed has b1 and b3 (simulating gap at b2)
        agg.seedHistory(
            "NIFTY",
            Timeframe.M5,
            listOf(
                Candle(b3, 25360.0, 25380.0, 25350.0, 25370.0, 120.0),
                Candle(b1, 25400.0, 25410.0, 25380.0, 25390.0, 100.0)
            ),
            nowMillis = openNseMillis
        )

        // Backfill supplies b2 + duplicate b1 -> must preserve b1, insert b2, keep b3 sorted ascending
        agg.mergeBackfilledCandles(
            "NIFTY",
            Timeframe.M5,
            listOf(
                Candle(b2, 25390.0, 25395.0, 25355.0, 25360.0, 150.0),
                Candle(b1, 25400.0, 25410.0, 25380.0, 25390.0, 100.0)
            ),
            nowMillis = openNseMillis
        )

        val series = agg.getCandles("NIFTY")[Timeframe.M5].orEmpty()
        assertEquals(listOf(b1, b2, b3), series.map { it.timestamp })
    }

    @Test
    fun `detectMissingRanges identifies session gap and skips overnight closed hours`() {
        val b0915 = ZonedDateTime.of(2026, 12, 29, 9, 15, 0, 0, ist).toInstant()
        val b0920 = ZonedDateTime.of(2026, 12, 29, 9, 20, 0, 0, ist).toInstant()
        val b0935 = ZonedDateTime.of(2026, 12, 29, 9, 35, 0, 0, ist).toInstant()

        val existing = listOf(
            Candle(b0915, 25400.0, 25410.0, 25390.0, 25405.0, 10.0),
            Candle(b0920, 25405.0, 25412.0, 25395.0, 25400.0, 10.0),
            // missing 09:25 and 09:30
            Candle(b0935, 25380.0, 25390.0, 25370.0, 25385.0, 10.0)
        )
        val from = ZonedDateTime.of(2026, 12, 29, 8, 0, 0, 0, ist).toInstant().toEpochMilli()
        val to = ZonedDateTime.of(2026, 12, 29, 9, 36, 0, 0, ist).toInstant().toEpochMilli()

        val gaps = CandleValidation.detectMissingRanges(
            existing = existing,
            tf = Timeframe.M5,
            segment = MarketSegment.NSE,
            fromMillis = from,
            toMillis = to
        )
        assertEquals(1, gaps.size)
        assertEquals(2, gaps.single().missingBuckets)
        assertEquals(
            ZonedDateTime.of(2026, 12, 29, 9, 25, 0, 0, ist).toInstant().toEpochMilli(),
            gaps.single().fromMillis
        )
    }

    @Test
    fun `warmUpFromDatabaseOrSeed does not invent synthetic candles for live Indian segments`() = runTest {
        val agg = CandleAggregator()
        val nifty = Instrument(
            symbol = "NIFTY",
            displayName = "NIFTY 50",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 65,
            tickSize = BigDecimal("0.05"),
            ltp = BigDecimal("25328.20"),
            previousClose = BigDecimal("25390.00"),
            dayHigh = BigDecimal("25428.95"),
            dayLow = BigDecimal("25320.00"),
            volume = 1_000_000L
        )
        agg.warmUpFromDatabaseOrSeed(listOf(nifty), nowMillis = openNseMillis)
        assertTrue(agg.getCandles("NIFTY")[Timeframe.M5].orEmpty().isEmpty())
    }

    @Test
    fun `validateTick rejects future timestamps beyond clock skew tolerance`() {
        val res = CandleValidation.validateTick(
            symbol = "NIFTY",
            price = 25328.20,
            exchangeTimestampMillis = openNseMillis + 600_000L,
            segment = MarketSegment.NSE,
            nowMillis = openNseMillis
        )
        assertTrue(res is TickValidationResult.Rejected)
        assertEquals(TickRejectionReason.FUTURE_TIMESTAMP, (res as TickValidationResult.Rejected).reason)
    }

    @Test
    fun `OHLC matrix validation passes for indices, stocks, options, and MCX across 1m, 5m, and 15m`() {
        data class TestContract(
            val symbol: String,
            val exchange: String,
            val token: String,
            val segment: MarketSegment,
            val type: InstrumentType,
            val open: Double,
            val high: Double,
            val low: Double,
            val close: Double
        )

        val contracts = listOf(
            // Indices
            TestContract("NIFTY", "NSE", "99926000", MarketSegment.NSE, InstrumentType.STOCK, 25350.0, 25410.25, 25320.50, 25388.75),
            TestContract("SENSEX", "BSE", "99919000", MarketSegment.BSE, InstrumentType.STOCK, 82500.0, 82680.0, 82410.0, 82605.0),
            // Stocks
            TestContract("RELIANCE", "NSE", "2885", MarketSegment.NSE, InstrumentType.STOCK, 1285.0, 1298.40, 1281.20, 1294.15),
            // Options
            TestContract("NIFTY29DEC2625300CE", "NFO", "45123", MarketSegment.NSE, InstrumentType.OPTIONS, 142.50, 168.75, 136.10, 159.20),
            TestContract("SENSEX29DEC2680000PE", "BFO", "88411", MarketSegment.BSE, InstrumentType.OPTIONS, 310.0, 355.50, 295.0, 341.25),
            // MCX
            TestContract("GOLD26DECFUT", "MCX", "425001", MarketSegment.MCX, InstrumentType.FUTURES, 78200.0, 78480.0, 78110.0, 78395.0),
            TestContract("CRUDEOIL26NOVFUT", "MCX", "425002", MarketSegment.MCX, InstrumentType.FUTURES, 5910.0, 5965.0, 5888.0, 5948.0)
        )

        val timeframes = listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15)
        val bucketStart = ZonedDateTime.of(2026, 12, 29, 10, 0, 0, 0, ist).toInstant().toEpochMilli()

        for (c in contracts) {
            val agg = CandleAggregator()
            agg.registerSegment(c.symbol, c.segment)
            agg.registerInstrumentType(c.symbol, c.type)
            agg.registerExchangeToken(c.symbol, c.exchange, c.token)

            val ticks = listOf(
                c.open to 1_000L,
                c.high to 10_000L,
                c.low to 25_000L,
                c.close to 40_000L
            )
            ticks.forEachIndexed { idx, (px, offsetMs) ->
                agg.onTick(
                    PriceTick(
                        symbol = c.symbol,
                        ltp = BigDecimal.valueOf(px),
                        timestampMillis = bucketStart + offsetMs,
                        volume = 100L * (idx + 1),
                        exchange = c.exchange,
                        token = c.token,
                        receiveTimeMillis = bucketStart + offsetMs + 50L
                    )
                )
            }

            for (tf in timeframes) {
                val bar = agg.getCandles(c.symbol, includeInProgress = true)[tf]?.singleOrNull()
                assertNotNull("Expected ${c.symbol} ${tf.label} bar", bar)
                assertEquals("${c.symbol} ${tf.label} open", c.open, bar!!.open, 0.01)
                assertEquals("${c.symbol} ${tf.label} high", c.high, bar.high, 0.01)
                assertEquals("${c.symbol} ${tf.label} low", c.low, bar.low, 0.01)
                assertEquals("${c.symbol} ${tf.label} close", c.close, bar.close, 0.01)
                assertEquals("${c.symbol} ${tf.label} volume", 300.0, bar.volume, 0.01)
            }
            assertEquals("Expected zero rejections for ${c.symbol}", 0L, agg.rejectedTickCount)
        }
    }

    @Test
    fun `parseAngelCandleDataResponse validates OHLC, deduplicates, sorts ascending, and drops corrupt bars`() {
        val body = """
            {
              "status": true,
              "data": [
                ["2026-12-29T09:20:00+05:30", 25390.0, 25405.0, 25355.0, 25360.0, 1200],
                ["2026-12-29T09:15:00+05:30", 25400.0, 25410.0, 25380.0, 25390.0, 1500],
                ["2026-12-29T09:15:00+05:30", 25400.0, 25412.0, 25380.0, 25392.0, 1550],
                ["2026-12-29T09:25:00+05:30", -10.0, 25400.0, 25300.0, 25350.0, 500],
                ["2026-12-29T09:30:00+05:30", 25360.0, 25300.0, 25380.0, 25350.0, 500],
                ["bad-ts", 25360.0, 25380.0, 25350.0, 25370.0, 500]
              ]
            }
        """.trimIndent()

        val parsed = AngelOnePriceFeed.parseAngelCandleDataResponse(body)
        assertEquals(2, parsed.size)
        assertEquals(25392.0, parsed[0].close, 0.01) // latest deduped 09:15 wins
        assertEquals(25360.0, parsed[1].close, 0.01) // 09:20 sorted ascending
        assertTrue(parsed.all { CandleValidation.isValidCandle(it) })
    }

    @Test
    fun `formatCandleRangeBounds always ensures todate is at least 1 minute after fromdate`() {
        val base = ZonedDateTime.of(2026, 12, 29, 10, 5, 10, 0, ist).toInstant().toEpochMilli()
        val (fromStr, toStr) = AngelOnePriceFeed.formatCandleRangeBounds(base, base + 15_000L)
        assertEquals("2026-12-29 10:05", fromStr)
        assertEquals("2026-12-29 10:06", toStr)
    }

    @Test
    fun `parseBinanceKlines validates OHLC and rejects corrupt rows`() {
        val body = """
            [
              [1766980200000, "95000.0", "95200.0", "94900.0", "95100.0", "12.5", 1766980259999, "100", 50, "7.5"],
              [1766980260000, "95100.0", "94000.0", "95500.0", "95200.0", "10.0", 1766980319999, "100", 50, "5.0"],
              [0, "95100.0", "95200.0", "95000.0", "95150.0", "1.0", 0, "0", 1, "0.5"]
            ]
        """.trimIndent()

        val parsed = com.example.data.history.HistoricalCandleRepository.parseBinanceKlines(body)
        assertEquals(1, parsed.size)
        assertEquals(95100.0, parsed.single().close, 0.01)
        assertEquals(2.5, parsed.single().delta ?: 0.0, 0.001)
    }

    @Test
    fun `96h weekend gap backfill detects Friday missing session bars and skips Saturday and Sunday`() {
        // Friday 25 Dec is not used (use Friday 18 Dec 2026 -> Monday 21 Dec 2026)
        val fri1515 = ZonedDateTime.of(2026, 12, 18, 15, 15, 0, 0, ist).toInstant()
        val mon0915 = ZonedDateTime.of(2026, 12, 21, 9, 15, 0, 0, ist).toInstant()
        val mon0925 = ZonedDateTime.of(2026, 12, 21, 9, 25, 0, 0, ist).toInstant()
        val mon0930 = ZonedDateTime.of(2026, 12, 21, 9, 30, 0, 0, ist).toInstant().toEpochMilli()

        val agg = CandleAggregator()
        agg.registerSegment("NIFTY", MarketSegment.NSE)
        agg.seedHistory(
            "NIFTY",
            Timeframe.M5,
            listOf(
                Candle(fri1515, 25300.0, 25320.0, 25290.0, 25310.0, 100.0),
                Candle(mon0915, 25310.0, 25330.0, 25305.0, 25325.0, 120.0),
                // Missing Mon 09:20
                Candle(mon0925, 25325.0, 25340.0, 25318.0, 25335.0, 110.0)
            ),
            nowMillis = mon0930
        )

        val gaps = agg.detectMissingRanges(
            symbol = "NIFTY",
            tf = Timeframe.M5,
            fromMillis = fri1515.toEpochMilli(),
            toMillis = mon0930 - 1_000L
        )
        assertEquals(2, gaps.size)
        // Gap 1: Friday 15:20 and 15:25 (2 bars before 15:30 close)
        assertEquals(2, gaps[0].missingBuckets)
        assertEquals(
            ZonedDateTime.of(2026, 12, 18, 15, 20, 0, 0, ist).toInstant().toEpochMilli(),
            gaps[0].fromMillis
        )
        assertEquals(
            ZonedDateTime.of(2026, 12, 18, 15, 30, 0, 0, ist).toInstant().toEpochMilli(),
            gaps[0].toMillis
        )
        // Gap 2: Monday 09:20 (Saturday & Sunday completely skipped)
        assertEquals(1, gaps[1].missingBuckets)
        assertEquals(
            ZonedDateTime.of(2026, 12, 21, 9, 20, 0, 0, ist).toInstant().toEpochMilli(),
            gaps[1].fromMillis
        )
    }
}
