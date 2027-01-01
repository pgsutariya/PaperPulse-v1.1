package com.example

import com.example.domain.analysis.MmcConceptId
import com.example.domain.analysis.MmcDirection
import com.example.domain.analysis.MmcFrameworkEngine
import com.example.domain.analysis.MmcGapType
import com.example.domain.analysis.MmcSizingInput
import com.example.domain.analysis.MmcTradingMode
import com.example.domain.analysis.VwapAssetGroup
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

class MmcFrameworkEngineTest {

    private fun testInstrument(symbol: String = "NIFTY", segment: MarketSegment = MarketSegment.NSE): Instrument =
        Instrument(
            symbol = symbol,
            displayName = "Nifty 50",
            segment = segment,
            type = InstrumentType.STOCK,
            lotSize = 25,
            tickSize = BigDecimal("0.05"),
            ltp = BigDecimal("24500.00"),
            previousClose = BigDecimal("24480.00"),
            dayHigh = BigDecimal("24600.00"),
            dayLow = BigDecimal("24400.00"),
            volume = 1_000_000L
        )

    @Test
    fun positionSizing_matchesExampleA_5mNiftyScalp() {
        val result = MmcFrameworkEngine.calculatePositionSize(
            MmcSizingInput(
                capital = 100_000.0,
                riskPct = 1.0,
                entryPrice = 24_505.0,
                structuralSl = 24_480.0,
                atr14 = 25.0, // 0.20 * 25 = 5 pt buffer -> hard SL 24,475 -> 30 pt risk
                mode = MmcTradingMode.SCALP_5M,
                optionDelta = 0.50,
                lotSize = 25
            )
        )
        assertTrue(result.isValid)
        assertTrue(result.isLong)
        assertEquals(1_000.0, result.riskAmount, 0.01)
        assertEquals(5.0, result.atrBuffer, 0.01)
        assertEquals(24_475.0, result.hardSl, 0.01)
        assertEquals(30.0, result.totalRiskPoints, 0.01)
        assertEquals(33.33, result.rawUnits, 0.02)
        assertEquals(15.0, result.optionRiskPoints, 0.01)
        assertEquals(66.66, result.rawOptionQty, 0.05)
        // Rounded DOWN to valid 25-unit lot size -> 2 lots = 50 qty (max loss = 750 <= 1000)
        assertEquals(2, result.lotCount)
        assertEquals(50, result.lotRoundedOptionQty)
        assertTrue(result.maxLossAtLots <= result.riskAmount)
    }

    @Test
    fun positionSizing_matchesExampleB_1hEquitySwing() {
        val result = MmcFrameworkEngine.calculatePositionSize(
            MmcSizingInput(
                capital = 100_000.0,
                riskPct = 1.0,
                entryPrice = 1_204.0,
                structuralSl = 1_188.0,
                atr14 = 11.42, // 0.35 * 11.42 = 3.997 buffer -> hard SL 1,184.003 -> 50 shares
                mode = MmcTradingMode.SWING_H1_D1,
                optionDelta = 1.0,
                lotSize = 1
            )
        )
        assertTrue(result.isValid)
        assertEquals(20.0, result.totalRiskPoints, 0.05)
        assertEquals(50, result.wholeUnits)
        assertEquals(1_264.0, result.target1to3, 0.2)
    }

    @Test
    fun detectGapismAndInverse_flipsBullishVoidToInverseBearish() {
        val start = Instant.parse("2026-12-30T04:00:00Z")
        val bars = mutableListOf<Candle>()
        // Create 20 calm baseline candles inside 2026-12-30
        for (i in 0 until 20) {
            bars.add(
                Candle(
                    timestamp = start.plusSeconds(i * 300L),
                    open = 100.0,
                    high = 101.0,
                    low = 99.0,
                    close = 100.2,
                    volume = 1000.0
                )
            )
        }
        // Bullish FVG: bar[20].high = 101.0, bar[21] impulse, bar[22].low = 104.0 (void 101..104)
        bars.add(Candle(start.plusSeconds(20 * 300L), 100.2, 101.0, 99.8, 100.8, 1200.0))
        bars.add(Candle(start.plusSeconds(21 * 300L), 101.0, 106.0, 101.0, 105.5, 3000.0))
        bars.add(Candle(start.plusSeconds(22 * 300L), 105.0, 106.5, 104.0, 105.0, 1500.0))
        // Collapse cleanly below the bullish FVG low (101.0) -> Inverse Gapism Bearish (IFVG)
        bars.add(Candle(start.plusSeconds(23 * 300L), 104.5, 104.6, 101.2, 101.5, 2200.0))
        bars.add(Candle(start.plusSeconds(24 * 300L), 101.5, 101.8, 98.5, 99.0, 2800.0))

        val gap = MmcFrameworkEngine.detectGapismAndInverse(bars, atr14 = 2.0, group = VwapAssetGroup.CRYPTO)
        assertEquals(MmcGapType.INVERSE_BEARISH, gap.type)
        assertEquals(MmcDirection.BEARISH, gap.flippedToPolarity)
        assertTrue(gap.type.isInverse)
    }

    @Test
    fun evaluateInstrument_returnsAllTwelveConcepts() {
        val start = Instant.parse("2026-12-30T04:00:00Z")
        val bars = (0 until 32).map { i ->
            val base = 24500.0 + (i % 5) * 4.0
            Candle(
                timestamp = start.plusSeconds(i * 300L),
                open = base,
                high = base + 12.0,
                low = base - 10.0,
                close = base + if (i % 2 == 0) 6.0 else -4.0,
                volume = if (i == 10) 5000.0 else 1000.0
            )
        } + Candle(
            // Bullish spring trap + lower wick rejection + CCP close back inside range
            timestamp = start.plusSeconds(32 * 300L),
            open = 24502.0,
            high = 24518.0,
            low = 24470.0,
            close = 24516.0,
            volume = 3500.0
        )

        val item = MmcFrameworkEngine.evaluateInstrument(
            instrument = testInstrument(),
            candles = bars,
            timeframe = Timeframe.M5,
            mode = MmcTradingMode.SCALP_5M,
            nowMs = Instant.parse("2026-12-30T04:30:00Z").toEpochMilli() // 10:00 IST active window
        )

        assertNotNull(item)
        item!!
        assertEquals(MmcConceptId.entries.size, item.checks.size)
        assertTrue(item.inActiveWindow)
        assertTrue(item.checks.first { it.id == MmcConceptId.CCP_SPRING }.passed)
        assertTrue(item.checks.first { it.id == MmcConceptId.WICK_LINE }.passed)
        assertEquals(MmcDirection.BULLISH, item.activeDirection)
        assertTrue(item.passedCount >= 4)
        assertTrue("Expected score >= 35, was ${item.confluenceScore}", item.confluenceScore >= 35)
    }

    @Test
    fun isInActiveWindow_respectsNseChopHours() {
        val openMs = Instant.parse("2026-12-30T04:30:00Z").toEpochMilli()  // 10:00 IST
        val chopMs = Instant.parse("2026-12-30T07:00:00Z").toEpochMilli()  // 12:30 IST
        val closeMs = Instant.parse("2026-12-30T09:15:00Z").toEpochMilli() // 14:45 IST
        assertTrue(MmcFrameworkEngine.isInActiveWindow(VwapAssetGroup.INDIA, openMs))
        assertFalse(MmcFrameworkEngine.isInActiveWindow(VwapAssetGroup.INDIA, chopMs))
        assertTrue(MmcFrameworkEngine.isInActiveWindow(VwapAssetGroup.INDIA, closeMs))
    }

    @Test
    fun conceptCatalog_containsAllConceptsSeparately() {
        assertEquals(13, MmcFrameworkEngine.conceptCatalog.size)
        assertTrue(MmcFrameworkEngine.conceptCatalog.any { it.id == MmcConceptId.GAPISM })
        assertTrue(MmcFrameworkEngine.conceptCatalog.any { it.id == MmcConceptId.INVERSE_GAPISM })
        assertEquals(5, MmcFrameworkEngine.assetProfiles.size)
    }

    @Test
    fun analyzeForChart_includesTradePlanWithSlAndTargets1To3() {
        val start = Instant.parse("2026-12-30T04:00:00Z")
        val bars = (0 until 34).map { i ->
            val base = 1000.0 + (i % 6) * 2.0
            Candle(
                timestamp = start.plusSeconds(i * 300L),
                open = base,
                high = base + 5.0,
                low = base - 4.0,
                close = base + if (i % 2 == 0) 2.5 else -1.5,
                volume = if (i == 12) 4500.0 else 1000.0
            )
        }
        val overlay = MmcFrameworkEngine.analyzeForChart(
            candles = bars,
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            symbol = "RELIANCE"
        )
        assertTrue(overlay.hasData)
        assertNotNull(overlay.tradePlan)
        val tp = overlay.tradePlan!!
        assertTrue(tp.armedIst.endsWith("IST"))
        if (tp.isLong) {
            assertTrue(tp.origSl < tp.entryPrice)
            assertTrue(tp.entryPrice < tp.t1 && tp.t1 < tp.t2 && tp.t2 < tp.t3)
        } else {
            assertTrue(tp.origSl > tp.entryPrice)
            assertTrue(tp.entryPrice > tp.t1 && tp.t1 > tp.t2 && tp.t2 > tp.t3)
        }
    }
}
