package com.example

import com.example.data.feed.live.CryptoFuturesOptionsFeed
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.McxCommoditiesWsFeed
import com.example.data.notifications.TelegramAlertClient
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import kotlin.math.abs

class MultiAssetWebSocketConnectorsTest {

    private fun testCryptoOption() = Instrument(
        symbol = "BTC-26NOV-95000C",
        displayName = "BTC 95000 Call Option",
        segment = MarketSegment.CRYPTO,
        type = InstrumentType.OPTIONS,
        lotSize = 1,
        tickSize = BigDecimal("0.50"),
        ltp = BigDecimal("1480.00"),
        previousClose = BigDecimal("1295.00"),
        dayHigh = BigDecimal("1520.00"),
        dayLow = BigDecimal("1280.00"),
        volume = 1000L,
        strikePrice = BigDecimal("95000.00"),
        optionType = OptionType.CE
    )

    @Test
    fun parsesBinanceFuturesMarkPriceAndFundingRate() {
        val raw = """
            {"stream":"btcusdt@markPrice@1s","data":{"e":"markPriceUpdate","E":1766000000000,"s":"BTCUSDT","p":"91520.5","i":"91470.0","r":"0.00012"}}
        """.trimIndent()
        val snap = CryptoFuturesOptionsFeed.parseBinanceFuturesMarkPrice(raw)
        assertNotNull(snap)
        assertEquals("BTCUSDT-PERP", snap!!.symbol)
        assertEquals("Binance USD-M", snap.exchange)
        assertEquals(91520.5, snap.markPrice!!, 1e-6)
        assertEquals(0.012, snap.fundingRatePct!!, 1e-6)
        assertTrue(snap.basisBps!! > 5.0)
    }

    @Test
    fun parsesBybitV5LinearTickerPayload() {
        val raw = """
            {"topic":"tickers.ETHUSDT","ts":1766000001000,"data":{"symbol":"ETHUSDT","lastPrice":"3248.50","markPrice":"3249.10","indexPrice":"3247.00","fundingRate":"0.0001","openInterest":"182500.5"}}
        """.trimIndent()
        val parsed = CryptoFuturesOptionsFeed.parseBybitTickerJson(raw)
        assertNotNull(parsed)
        assertEquals("ETHUSDT-PERP", parsed!!.symbol)
        assertEquals(3248.50, parsed.lastPrice!!, 1e-6)
        assertEquals(182500.5, parsed.snapshot.openInterest!!, 1e-6)
        assertEquals("Bybit V5", parsed.snapshot.exchange)
    }

    @Test
    fun parsesDeribitOptionTickerAndConvertsBtcPriceToUsd() {
        val raw = """
            {"jsonrpc":"2.0","method":"subscription","params":{"channel":"ticker.BTC-26NOV26-95000-C.100ms","data":{"instrument_name":"BTC-26NOV26-95000-C","index_price":92000.0,"mark_price":0.02,"last_price":0.021,"mark_iv":58.4,"open_interest":410.0,"timestamp":1766000002000}}}
        """.trimIndent()
        val parsed = CryptoFuturesOptionsFeed.parseDeribitTickerJson(
            raw = raw,
            universe = mapOf("BTC-26NOV-95000C" to testCryptoOption())
        )
        assertNotNull(parsed)
        assertEquals("BTC-26NOV-95000C", parsed!!.symbol)
        assertEquals(1840.0, parsed.snapshot.markPrice!!, 1e-3)
        assertEquals(1932.0, parsed.lastPrice!!, 1e-3)
        assertEquals(58.4, parsed.snapshot.impliedVolPct!!, 1e-3)
    }

    @Test
    fun mcxParityBridgeConvertsPaxgAndGlobalCommoditiesAccurately() {
        val paxgRaw = """{"stream":"paxgusdt@trade","data":{"s":"PAXGUSDT","p":"2650.25"}}"""
        val paxg = McxCommoditiesWsFeed.parsePaxgTradePrice(paxgRaw)
        assertEquals(2650.25, paxg!!, 1e-6)

        val expectedGold10g = (2650.25 * 84.50 / 31.1035) * 10.0 * 1.06
        val gotGold10g = McxCommoditiesWsFeed.convertGlobalCommodityToMcxInr("GC=F", 2650.25, 84.50, 1.06)
        assertTrue(abs(gotGold10g - expectedGold10g) < 0.01)

        val copperInrKg = McxCommoditiesWsFeed.convertGlobalCommodityToMcxInr("HG=F", 4.10, 84.50)
        assertTrue(copperInrKg > 750.0 && copperInrKg < 780.0)
    }

    @Test
    fun feedTypesCoverIntendedSegmentsAndTelegramFormatsCleanly() {
        assertTrue(FeedType.CRYPTO_FO_LIVE.supportsSegment(MarketSegment.CRYPTO))
        assertTrue(FeedType.MCX_MULTI_WS.supportsSegment(MarketSegment.MCX))
        val msg = TelegramAlertClient.formatAlertMessage("NIFTY Big 10 BULLISH", "8/10 aligned (+112.4 pts)")
        assertTrue(msg.contains("PaperPulse Radar"))
        assertTrue(msg.contains("NIFTY Big 10 BULLISH"))
    }
}
