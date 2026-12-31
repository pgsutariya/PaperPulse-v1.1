package com.example

import com.example.domain.analysis.CprMomentumAtrEngine
import com.example.domain.analysis.CprMomentumConfig
import com.example.domain.analysis.CprWebhookEvent
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class CprMomentumAtrEngineTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    private fun testInstrument() = Instrument(
        symbol = "NIFTY",
        displayName = "Nifty 50",
        segment = MarketSegment.NSE,
        type = InstrumentType.STOCK,
        lotSize = 25,
        tickSize = BigDecimal("0.05"),
        ltp = BigDecimal("24200.00"),
        previousClose = BigDecimal("24000.00"),
        dayHigh = BigDecimal("24250.00"),
        dayLow = BigDecimal("24000.00"),
        volume = 1_000_000L
    )

    @Test
    fun cprPivotLevelsAndNarrowDetectionAreExact() {
        val narrow = CprMomentumAtrEngine.computeCprLevels(
            prevHigh = 24020.0,
            prevLow = 23980.0,
            prevClose = 24000.0,
            narrowThresholdPct = 0.25
        )
        assertEquals(24000.0, narrow.pivot, 0.001)
        assertEquals(24000.0, narrow.bc, 0.001)
        assertEquals(24000.0, narrow.tc, 0.001)
        assertEquals(24020.0, narrow.r1, 0.001)
        assertEquals(23980.0, narrow.s1, 0.001)
        assertEquals(24040.0, narrow.r2, 0.001)
        assertEquals(23960.0, narrow.s2, 0.001)
        assertTrue(narrow.isNarrow)

        val wide = CprMomentumAtrEngine.computeCprLevels(
            prevHigh = 24500.0,
            prevLow = 23800.0,
            prevClose = 24400.0,
            narrowThresholdPct = 0.25
        )
        assertFalse(wide.isNarrow)
        assertTrue(wide.cprWidthPct > 0.25)
    }

    @Test
    fun evaluatesIntradayBreakoutAndGeneratesValidWebhookJson() {
        val candles = mutableListOf<Candle>()
        // Day 1: tight flat range to produce Narrow CPR on Day 2
        var t1 = ZonedDateTime.of(2026, 12, 30, 9, 15, 0, 0, ist)
        repeat(20) {
            candles.add(Candle(t1.toInstant(), 24000.0, 24015.0, 23985.0, 24000.0, 50_000.0))
            t1 = t1.plusMinutes(5)
        }
        // Day 2: steady breakout rally above CPR top + VWAP + EMAs + RSI > 55
        var t2 = ZonedDateTime.of(2026, 12, 31, 9, 20, 0, 0, ist)
        var px = 24010.0
        repeat(35) { idx ->
            px += if (idx < 10) 4.0 else 12.0
            candles.add(Candle(t2.toInstant(), px - 6.0, px + 8.0, px - 8.0, px, 100_000.0 + idx * 1000.0))
            t2 = t2.plusMinutes(5)
        }

        val item = CprMomentumAtrEngine.evaluateInstrument(
            instrument = testInstrument(),
            candles = candles,
            timeframe = Timeframe.M5,
            baseConfig = CprMomentumConfig(narrowThresholdPct = 0.25, moveBeAfterTp1 = true),
            nowMs = Instant.parse("2026-12-31T06:00:00Z").toEpochMilli()
        )
        assertNotNull(item)
        item!!
        assertTrue("Expected prior-session CPR", item.cpr.isPriorSession)
        assertTrue("Expected Narrow CPR from tight Day 1", item.cpr.isNarrow)
        assertTrue("Expected TP1 < TP2 < TP3 for bullish projection", item.tp1 < item.tp2 && item.tp2 < item.tp3)

        val json = CprMomentumAtrEngine.buildWebhookJson(item, CprWebhookEvent.ENTRY)
        assertTrue(json.contains("\"strategy\": \"CPR_MOM_V6\""))
        assertTrue(json.contains("\"ticker\": \"NIFTY\""))
        assertTrue(json.contains("\"event\": \"ENTRY\""))
        assertTrue(json.contains("\"secret\": \"{{WEBHOOK_SECRET}}\""))
        assertTrue(json.contains("\"qty_pct\": 100"))
    }
}
