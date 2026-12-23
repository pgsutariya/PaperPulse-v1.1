package com.example

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionLegQuote
import com.example.domain.hub.ToolAvailability
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.options.IntradayOptionRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class IntradayOptionRecorderTest {

    private fun makeSnap(
        epochMillis: Long,
        atmCe: Double,
        atmPe: Double,
        ceVol: Long,
        peVol: Long,
        atmCeOi: Long,
        atmPeOi: Long
    ): OptionChainSnapshot {
        val strikes = listOf(23900L, 24000L, 24100L)
        val rows = strikes.mapIndexed { idx, k ->
            val bdK = BigDecimal.valueOf(k)
            val isAtm = k == 24000L
            OptionChainRow(
                strikePrice = bdK,
                isAtm = isAtm,
                call = OptionLegQuote(
                    symbol = "NIFTY${k}CE",
                    tradingSymbol = "NIFTY $k CE",
                    exchange = "NFO",
                    symbolToken = "${100 + idx}",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 75,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = bdK,
                    optionType = OptionType.CE,
                    expiryLabel = "26DEC2026",
                    ltp = BigDecimal.valueOf(if (isAtm) atmCe else 60.0),
                    openInterest = if (isAtm) atmCeOi else 1_000_000L,
                    volume = if (isAtm) ceVol else 100_000L
                ),
                put = OptionLegQuote(
                    symbol = "NIFTY${k}PE",
                    tradingSymbol = "NIFTY $k PE",
                    exchange = "NFO",
                    symbolToken = "${200 + idx}",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 75,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = bdK,
                    optionType = OptionType.PE,
                    expiryLabel = "26DEC2026",
                    ltp = BigDecimal.valueOf(if (isAtm) atmPe else 55.0),
                    openInterest = if (isAtm) atmPeOi else 1_100_000L,
                    volume = if (isAtm) peVol else 100_000L
                )
            )
        }
        return OptionChainSnapshot(
            underlying = "NIFTY",
            exchange = "NFO",
            spotPrice = BigDecimal("24000"),
            spotChange = BigDecimal.ZERO,
            spotChangePercent = BigDecimal.ZERO,
            expiry = "26DEC2026",
            availableExpiries = listOf("26DEC2026"),
            rows = rows,
            atmStrike = BigDecimal("24000"),
            totalCallOi = rows.sumOf { it.call?.openInterest ?: 0L },
            totalPutOi = rows.sumOf { it.put?.openInterest ?: 0L },
            pcr = 1.0,
            maxPainStrike = BigDecimal("24000"),
            atmIvPercent = 15.0,
            greeksSourceLabel = "TEST",
            updatedAtMillis = epochMillis
        )
    }

    @Test
    fun bucketsByMinuteAndComputesWeightedVwap() {
        val base = 1_760_000_040_000L // aligned cleanly inside one minute
        var hist = IntradayOptionRecorder.recordSnapshot(
            emptyList(),
            makeSnap(base, atmCe = 100.0, atmPe = 100.0, ceVol = 500L, peVol = 500L, atmCeOi = 2_000_000L, atmPeOi = 1_800_000L)
        )
        assertEquals(1, hist.size)
        assertEquals(200.0, hist.last().straddlePremium, 0.01)

        // Same minute updates in place
        hist = IntradayOptionRecorder.recordSnapshot(
            hist,
            makeSnap(base + 10_000L, atmCe = 110.0, atmPe = 90.0, ceVol = 600L, peVol = 600L, atmCeOi = 2_100_000L, atmPeOi = 1_850_000L)
        )
        assertEquals("Same-minute tick should replace last bucket", 1, hist.size)
        assertEquals(2_100_000L, hist.last().strikes["24000"]?.callOi)

        // Next minute appends and weights VWAP by volume delta (1200 @ 200, +3800 @ 150)
        hist = IntradayOptionRecorder.recordSnapshot(
            hist,
            makeSnap(base + 60_000L, atmCe = 80.0, atmPe = 70.0, ceVol = 2500L, peVol = 2500L, atmCeOi = 2_300_000L, atmPeOi = 1_900_000L)
        )
        assertEquals(2, hist.size)
        val expectedVwap = (200.0 * 1200.0 + 150.0 * 3800.0) / 5000.0
        assertEquals(expectedVwap, hist.last().straddleVwap, 0.01)

        // Manual snap appends even within same minute
        hist = IntradayOptionRecorder.recordSnapshot(
            hist,
            makeSnap(base + 65_000L, atmCe = 75.0, atmPe = 75.0, ceVol = 2500L, peVol = 2500L, atmCeOi = 2_350_000L, atmPeOi = 1_920_000L),
            forceNewPoint = true
        )
        assertEquals(3, hist.size)
        assertEquals(listOf("23900", "24000", "24100"), IntradayOptionRecorder.availableStrikeKeys(hist))
    }

    @Test
    fun zeroVolumeFallsBackCleanlyToTwap() {
        val vwap = IntradayOptionRecorder.computeRunningVwap(
            prior = listOf(200.0 to 0L, 180.0 to 0L),
            currentPrice = 160.0,
            currentCumVol = 0L
        )
        assertEquals(180.0, vwap, 0.01)
    }

    @Test
    fun toolHubPromotesMultiStrikeOiAndStraddleToLive() {
        listOf("opt_multi_strike_oi", "opt_straddle").forEach { id ->
            val item = ToolHubRegistry.items.first { it.id == id }
            assertEquals("Expected $id to be LIVE", ToolAvailability.LIVE, item.availability)
            assertNotNull("Expected destination for $id", item.destination)
        }
        val (live, total) = ToolHubRegistry.totalLiveCount()
        assertTrue("Expected most tools live now ($live/$total)", live >= total - 5)
    }
}
