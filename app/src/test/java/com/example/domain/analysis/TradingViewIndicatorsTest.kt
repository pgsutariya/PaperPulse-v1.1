package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class TradingViewIndicatorsTest {

    private fun buildTrendReversalCandles(
        start: Instant = Instant.parse("2026-12-20T04:00:00Z"),
        minutesStep: Long = 5,
        deltaValue: Double? = null
    ): List<Candle> {
        val list = mutableListOf<Candle>()
        var price = 100.0
        // 40 bars downtrend -> 45 bars sharp uptrend -> 35 bars downtrend
        for (i in 0 until 120) {
            val step = when {
                i < 40 -> -0.6
                i < 85 -> 1.15
                else -> -1.05
            }
            val open = price
            val close = (price + step).coerceAtLeast(10.0)
            val high = maxOf(open, close) + 0.45
            val low = minOf(open, close) - 0.45
            val vol = if (i in 40..44 || i in 85..89) 2500.0 else 1000.0 + (i % 5) * 120.0
            list += Candle(
                timestamp = start.plus(i * minutesStep, ChronoUnit.MINUTES),
                open = open,
                high = high,
                low = low,
                close = close,
                volume = vol,
                delta = deltaValue
            )
            price = close
        }
        return list
    }

    private fun buildMultiSessionCandles(zeroVolume: Boolean = false): List<Candle> {
        val day1 = Instant.parse("2026-12-21T04:00:00Z")
        val day2 = Instant.parse("2026-12-22T04:00:00Z")
        val list = mutableListOf<Candle>()
        for (d in 0..1) {
            val base = if (d == 0) day1 else day2
            var p = if (d == 0) 200.0 else 210.0
            for (i in 0 until 20) {
                val move = if (i % 2 == 0) 0.8 else -0.4
                val open = p
                val close = p + move
                val vol = if (zeroVolume) 0.0 else 1200.0 + i * 100.0
                list += Candle(
                    timestamp = base.plus(i * 15L, ChronoUnit.MINUTES),
                    open = open,
                    high = maxOf(open, close) + 0.6,
                    low = minOf(open, close) - 0.5,
                    close = close,
                    volume = vol
                )
                p = close
            }
        }
        return list
    }

    @Test
    fun halfTrend_detectsFlipsWithSlAndThreeTargetsAndTracksHits() {
        val candles = buildTrendReversalCandles()
        val snap = HalfTrendSignalEngine.compute(candles)
        assertTrue("HalfTrend line should have data", snap.hasData)
        assertTrue("Expected at least one flip signal", snap.signals.isNotEmpty())
        snap.signals.forEach { sig ->
            assertEquals("Always 3 targets expected", 3, sig.targets.size)
            if (sig.isLong) {
                assertTrue(sig.stopLoss < sig.entryPrice)
                assertTrue(sig.targets[0].price > sig.entryPrice)
                assertTrue(sig.targets[2].price > sig.targets[1].price)
            } else {
                assertTrue(sig.stopLoss > sig.entryPrice)
                assertTrue(sig.targets[0].price < sig.entryPrice)
                assertTrue(sig.targets[2].price < sig.targets[1].price)
            }
        }
        assertTrue(
            "Expected at least one target hit across reversal run",
            snap.signals.any { s -> s.targets.any { it.hitIndex != null } }
        )
    }

    @Test
    fun luxyUtGodMode_scoresConfidence0To100AndFlagsChop() {
        val candles = buildTrendReversalCandles()
        val snap = LuxyUtGodModeEngine.compute(candles)
        assertTrue(snap.hasData)
        assertTrue(snap.signals.isNotEmpty())
        snap.signals.forEach { s ->
            assertTrue("Score must be 0..100, got ${s.confidenceScore}", s.confidenceScore in 0..100)
            assertTrue("Chop index must be 0..100", s.chopIndex in 0.0..100.0)
        }
    }

    @Test
    fun trendTargetRibbon_producesFiveEmasAndTargets() {
        val candles = buildTrendReversalCandles()
        val snap = TrendTargetRibbonEngine.compute(candles)
        assertTrue(snap.hasData)
        assertEquals(candles.size, snap.ema8.size)
        assertEquals(candles.size, snap.ema55.size)
        assertEquals(candles.size, snap.ribbonTrend.size)
        assertTrue("Expected bullish and bearish ribbon regimes", snap.ribbonTrend.contains(1) && snap.ribbonTrend.contains(-1))
        snap.signals.forEach { sig ->
            assertEquals(3, sig.targets.size)
        }
    }

    @Test
    fun selfAwareTrend_computesAdaptiveEfficiencyAndCleanliness() {
        val candles = buildTrendReversalCandles()
        val snap = SelfAwareTrendEngine.compute(candles)
        assertTrue(snap.hasData)
        assertEquals(candles.size, snap.efficiencyRatios.size)
        assertTrue(snap.efficiencyRatios.all { it in 0.0..1.0 })
        snap.signals.forEach { s ->
            assertTrue("Cleanliness score out of range: ${s.cleanlinessScore}", s.cleanlinessScore in 0..100)
            assertTrue(s.adaptiveMultiplier > 0.0)
        }
    }

    @Test
    fun precisionSniper_hidesSetupsBelowBGrade() {
        val candles = buildTrendReversalCandles()
        val snap = PrecisionSniperEngine.compute(candles)
        snap.signals.forEach { sig ->
            assertTrue("Every emitted signal must score >= B (58), got ${sig.score}", sig.score >= SniperGrade.B.minScore)
            assertTrue(sig.grade in listOf(SniperGrade.A_PLUS, SniperGrade.A, SniperGrade.B))
        }
    }

    @Test
    fun sessionVolumeProfile_splitsSessionsAndHandlesZeroVolumeFallback() {
        val volCandles = buildMultiSessionCandles(zeroVolume = false)
        val snap = SessionVolumeProfileEngine.compute(volCandles, Timeframe.M15, MarketSegment.NSE)
        assertTrue(snap.hasData)
        assertTrue(snap.hasVolumeFeed)
        assertEquals("Expected 2 NSE sessions", 2, snap.sessions.size)
        snap.sessions.forEach { block ->
            assertTrue(block.pocPrice in block.sessionLow..block.sessionHigh)
            assertTrue(block.valPrice <= block.vahPrice)
            assertTrue(block.rows.any { it.isPoc })
        }

        val noVolCandles = buildMultiSessionCandles(zeroVolume = true)
        val tpoSnap = SessionVolumeProfileEngine.compute(noVolCandles, Timeframe.M15, MarketSegment.FOREX)
        assertTrue(tpoSnap.hasData)
        assertFalse("Zero-volume feed must be flagged honestly", tpoSnap.hasVolumeFeed)
    }

    @Test
    fun volumeFootprint_resetsCvdPerSessionAndMarksEstimatedVsLiveHonestly() {
        val estimatedCandles = buildMultiSessionCandles(zeroVolume = false)
        val estSnap = TradingViewFootprintEngine.compute(estimatedCandles, MarketSegment.NSE)
        assertTrue(estSnap.hasData)
        assertTrue(estSnap.hasVolumeFeed)
        assertTrue("OHLCV-synthesized footprint must be badged estimated", estSnap.bars.all { it.isEstimated })

        // Verify CVD resets on session 2 (index 20)
        val day2FirstBar = estSnap.bars.firstOrNull { it.index == 20 }
        assertNotNull(day2FirstBar)
        assertEquals(
            "Session CVD must reset at new session start",
            day2FirstBar!!.delta,
            day2FirstBar.cumulativeDelta,
            1e-6
        )

        // Bar with live candle.delta must report isEstimated == false
        val liveCandles = buildTrendReversalCandles(deltaValue = 350.0)
        val liveSnap = TradingViewFootprintEngine.compute(liveCandles, MarketSegment.CRYPTO)
        assertTrue(liveSnap.hasData)
        assertFalse("Live aggressor delta bars must not be marked estimated", liveSnap.bars.last().isEstimated)
        assertEquals(350.0, liveSnap.bars.last().delta, 1e-6)
        assertTrue(liveSnap.bars.last().rows.any { it.isPoc })
        assertTrue("70% VA must surround POC", liveSnap.bars.last().valPrice <= liveSnap.bars.last().pocPrice && liveSnap.bars.last().pocPrice <= liveSnap.bars.last().vahPrice)
        assertTrue("At least one row must be inside Value Area", liveSnap.bars.last().rows.any { it.inValueArea })
    }

    @Test
    fun footprintConfig_appliesCustomRowsAndImbalanceRatio() {
        val candles = buildTrendReversalCandles(deltaValue = 2200.0)
        val cfg = FootprintConfig(
            displayMode = FootprintDisplayMode.DELTA,
            rowsPerBar = 12,
            imbalanceRatio = 2.0,
            stackedCount = 3
        )
        val snap = TradingViewFootprintEngine.compute(candles, MarketSegment.CRYPTO, config = cfg)
        assertTrue(snap.hasData)
        assertEquals(12, snap.bars.last().rows.size)
        assertEquals(2.0, snap.imbalanceRatio, 1e-6)
        assertEquals(FootprintDisplayMode.DELTA, snap.config.displayMode)
    }

    @Test
    fun refinedShorts_insideBarPro_detectsBearishPinBreakout() {
        val base = Instant.parse("2026-12-22T03:45:00Z")
        val candles = mutableListOf<Candle>()
        // Warmup bars
        for (i in 0 until 20) {
            val p = 100.0 + (i % 3) * 0.4
            candles += Candle(base.plus(i * 5L, ChronoUnit.MINUTES), p, p + 1.0, p - 1.0, p + 0.2, 1000.0)
        }
        // Large bearish mother bar (range = 6.0, strong body)
        candles += Candle(base.plus(20 * 5L, ChronoUnit.MINUTES), 105.0, 105.2, 99.0, 99.4, 2400.0)
        // Compact inside bar with strong upper rejection wick (pin bar inside mother)
        candles += Candle(base.plus(21 * 5L, ChronoUnit.MINUTES), 100.0, 102.0, 99.6, 99.9, 900.0)
        // Confirmation breakdown close below inside bar low
        candles += Candle(base.plus(22 * 5L, ChronoUnit.MINUTES), 99.8, 100.0, 97.5, 97.8, 1800.0)

        val snap = RefinedShortsStrategiesEngine.compute(candles, MarketSegment.NSE)
        assertTrue("Expected Inside Bar Pro bearish signal", snap.insideBars.isNotEmpty())
        val ib = snap.insideBars.last()
        assertFalse(ib.isLong)
        assertTrue(ib.hasRejectionPin)
        assertNotNull("Expected confirmed breakout trigger index", ib.triggerIndex)
        assertTrue(ib.qualityScore >= 55)
    }

    @Test
    fun refinedShorts_fiveEmaReversal_triggersDetachedAlertCandle() {
        val base = Instant.parse("2026-12-22T03:45:00Z")
        val candles = mutableListOf<Candle>()
        var p = 100.0
        for (i in 0 until 25) {
            val open = p
            val close = p + 1.5
            candles += Candle(base.plus(i * 15L, ChronoUnit.MINUTES), open, close + 0.3, open - 0.1, close, 1500.0)
            p = close
        }
        // Detached alert candle completely above EMA5 with upper rejection wick
        val alertOpen = p + 4.0
        candles += Candle(base.plus(25 * 15L, ChronoUnit.MINUTES), alertOpen, alertOpen + 3.0, alertOpen - 0.5, alertOpen + 0.2, 2200.0)
        // Breakdown below alert low
        candles += Candle(base.plus(26 * 15L, ChronoUnit.MINUTES), alertOpen, alertOpen + 0.2, alertOpen - 4.0, alertOpen - 3.5, 2500.0)

        val snap = RefinedShortsStrategiesEngine.compute(candles, MarketSegment.NSE)
        assertTrue("Expected 5 EMA reversal short signal", snap.fiveEmaSignals.any { !it.isLong })
        val sig = snap.fiveEmaSignals.last()
        assertTrue(sig.target2 < sig.target1 && sig.target1 < sig.entryPrice)
    }

    @Test
    fun refinedShorts_fvgAndIfvg_flipsBrokenBullishFvgIntoInverseBear() {
        val base = Instant.parse("2026-12-22T03:45:00Z")
        val candles = mutableListOf<Candle>()
        for (i in 0 until 20) {
            candles += Candle(base.plus(i * 5L, ChronoUnit.MINUTES), 100.0, 100.8, 99.2, 100.1, 1000.0)
        }
        // Create clear bullish FVG (c0.high = 100.8, c2.low = 103.5)
        candles += Candle(base.plus(20 * 5L, ChronoUnit.MINUTES), 100.2, 106.0, 100.1, 105.5, 2400.0)
        candles += Candle(base.plus(21 * 5L, ChronoUnit.MINUTES), 105.5, 106.5, 103.5, 106.0, 1800.0)
        // Break cleanly back below FVG low (100.8) to trigger Inverse FVG flip
        candles += Candle(base.plus(22 * 5L, ChronoUnit.MINUTES), 105.8, 106.0, 98.5, 99.0, 2600.0)

        val snap = RefinedShortsStrategiesEngine.compute(candles, MarketSegment.NSE)
        assertTrue("Expected FVG detection", snap.fvgs.any { !it.isInverted })
        assertTrue("Expected Inverse FVG flip after close through gap", snap.fvgs.any { it.isInverted && it.kind == FvgClassification.INVERSE_BEAR })
    }

    @Test
    fun refinedShorts_anti5050Sweep_neverEmitsInsideMidRange() {
        val base = Instant.parse("2026-12-22T03:45:00Z")
        val candles = mutableListOf<Candle>()
        for (i in 0 until 35) {
            val wave = if (i % 4 < 2) 100.0 else 110.0
            candles += Candle(base.plus(i * 5L, ChronoUnit.MINUTES), wave, wave + 1.0, wave - 1.0, wave + 0.5, 1200.0)
        }
        // Sweep below range low (99.0) with long lower rejection wick closing back inside extreme
        candles += Candle(base.plus(35 * 5L, ChronoUnit.MINUTES), 100.5, 101.2, 95.0, 100.4, 2400.0)

        val snap = RefinedShortsStrategiesEngine.compute(candles, MarketSegment.NSE)
        snap.sweepSignals.forEach { sw ->
            assertFalse(
                "Anti-50/50 rule must never allow sweep entries inside 35%..65%",
                sw.rangePositionPct in 35.0..65.0
            )
            assertTrue("R:R must be >= 1.8", sw.rr >= 1.8)
        }
    }
}
