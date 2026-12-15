package com.example.domain.orderflow

import com.example.domain.model.MarketSegment
import com.example.domain.pattern.DeltaFlipPatternDetector
import com.example.domain.pattern.PatternDetectionContext
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.pattern.WhaleOrderflowDetectorShared
import com.example.domain.pattern.WhalePivotPatternDetector
import com.example.domain.score.EntryType
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.TrackedSetup
import com.example.domain.score.WhaleFootprintSetupScope
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class WhalePivotDeltaFlipEngineTest {

    private val baseEpochMillis = 1_736_913_600_000L // 2025-01-15 04:00:00 UTC (09:30 IST)
    private val barMs = Timeframe.M15.durationMillis

    private fun candleAt(
        idx: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double,
        delta: Double? = null
    ): Candle = Candle(
        timestamp = Instant.ofEpochMilli(baseEpochMillis + idx * barMs),
        open = open,
        high = high,
        low = low,
        close = close,
        volume = volume,
        delta = delta
    )

    @Test
    fun bullishWhalePivotFiresWithAbsorptionWhaleClusterAndDeltaFlip() {
        val candles = mutableListOf<Candle>()
        // 20 bars drifting down toward 574 with steady ~10,000 volume and modest red pressure.
        for (i in 0 until 20) {
            val base = 592.0 - i * 0.85
            candles += candleAt(
                idx = i,
                open = base + 0.4,
                high = base + 0.9,
                low = base - 0.8,
                close = base - 0.4,
                volume = 10_000.0
            )
        }
        // Bar 20: heavy sell-off bar into local low with negative delta.
        candles += candleAt(
            idx = 20,
            open = 576.0,
            high = 576.5,
            low = 571.5,
            close = 572.0,
            volume = 18_000.0
        )
        // Bar 21: Whale Pivot reversal — deep lower wick absorption, strong close near high, 2.6x vol.
        candles += candleAt(
            idx = 21,
            open = 572.2,
            high = 578.8,
            low = 569.0,
            close = 578.4,
            volume = 28_000.0
        )

        val analysis = WhalePivotDeltaFlipEngine.evaluate(
            candles = candles,
            segment = MarketSegment.NSE
        )

        val sig = analysis.signals.lastOrNull { it.kind == WhaleOrderflowKind.WHALE_PIVOT }
        assertNotNull("Expected bullish WHALE_PIVOT signal on reversal bar", sig)
        sig!!
        assertTrue("Signal must be LONG", sig.isLong)
        assertEquals(21, sig.barIndex)
        assertTrue("Absorption pillar should be active", sig.hasAbsorption)
        assertTrue("Whale Aggression pillar should be active", sig.hasWhaleAggression)
        assertTrue("Delta Flip pillar should be active", sig.isDeltaFlip)
        assertTrue("SL must sit below entry and whale cluster", sig.stopLoss < sig.entryPrice)
        assertTrue("Targets must ascend above entry", sig.target1 > sig.entryPrice && sig.target2 > sig.target1)
        assertTrue(
            "Psychological target should be a clean 25-pt step above entry (600)",
            sig.psychologicalTarget >= 600.0 && sig.psychologicalTarget % 25.0 == 0.0
        )
        assertTrue("OHLCV-only run must remain honestly flagged as estimated", sig.isEstimated)
    }

    @Test
    fun bearishWhalePivotFiresAtLocalHighWithUpperWickAbsorption() {
        val candles = mutableListOf<Candle>()
        // 20 bars rallying up toward 24,480.
        for (i in 0 until 20) {
            val base = 24_240.0 + i * 11.5
            candles += candleAt(
                idx = i,
                open = base - 4.0,
                high = base + 9.0,
                low = base - 8.0,
                close = base + 5.0,
                volume = 50_000.0
            )
        }
        // Bar 20: climactic bullish push with positive delta.
        candles += candleAt(
            idx = 20,
            open = 24_470.0,
            high = 24_515.0,
            low = 24_465.0,
            close = 24_510.0,
            volume = 85_000.0
        )
        // Bar 21: Bearish Whale Pivot — long upper rejection wick, closes near low on surge volume.
        candles += candleAt(
            idx = 21,
            open = 24_508.0,
            high = 24_565.0,
            low = 24_452.0,
            close = 24_456.0,
            volume = 140_000.0
        )

        val analysis = WhalePivotDeltaFlipEngine.evaluate(
            candles = candles,
            segment = MarketSegment.NSE
        )

        val sig = analysis.signals.lastOrNull { it.kind == WhaleOrderflowKind.WHALE_PIVOT }
        assertNotNull("Expected bearish WHALE_PIVOT signal at swing high", sig)
        sig!!
        assertFalse("Signal must be SHORT", sig.isLong)
        assertTrue("Upper-wick absorption should be active", sig.hasAbsorption)
        assertTrue("Whale seller cluster should be active", sig.hasWhaleAggression)
        assertTrue("Bearish delta flip should be active", sig.isDeltaFlip)
        assertTrue("Short SL must be above entry", sig.stopLoss > sig.entryPrice)
        assertTrue("Short targets must descend below entry", sig.target1 < sig.entryPrice && sig.target2 < sig.target1)
    }

    @Test
    fun standaloneDeltaFlipDetectorAndMetadataRoundTripWork() {
        val candles = mutableListOf<Candle>()
        // 20 bars with an earlier swing low at bar 15 (985) and higher mid-range chop on bars 16..19.
        for (i in 0 until 20) {
            val lowVal = if (i == 15) 985.0 else 998.5
            candles += candleAt(
                idx = i,
                open = 1000.0,
                high = 1004.0,
                low = lowVal,
                close = 1000.2,
                volume = 10_000.0
            )
        }
        // Bar 20: negative delta bar well above the 985 swing low.
        candles += candleAt(
            idx = 20,
            open = 1002.0,
            high = 1002.5,
            low = 999.0,
            close = 999.2,
            volume = 11_000.0,
            delta = -4_500.0
        )
        // Bar 21: clean bullish Delta Flip mid-range (body close up, strong positive delta, no lower wick absorption).
        candles += candleAt(
            idx = 21,
            open = 999.5,
            high = 1002.6,
            low = 999.4,
            close = 1002.2,
            volume = 13_500.0,
            delta = 4_400.0
        )

        val detector = DeltaFlipPatternDetector(recentBarLookback = 3)
        val result = detector.detect(
            PatternDetectionContext(
                symbol = "RELIANCE",
                segment = MarketSegment.NSE,
                timeframe = Timeframe.M15,
                closedCandles = candles
            )
        )

        assertTrue("Expected DELTA_FLIP signal", result.signals.isNotEmpty())
        val sig = result.signals.last()
        assertEquals(PatternType.DELTA_FLIP, sig.patternType)
        assertEquals(TradeSide.LONG, sig.side)
        assertNotNull("Expected chart zone for delta flip", sig.zone)

        val meta = WhaleOrderflowDetectorShared.parseMetadata(sig)
        assertEquals(WhaleOrderflowKind.DELTA_FLIP, meta.kind)
        assertTrue("Parsed metadata should report delta flip", meta.isDeltaFlip)
        assertTrue("Bar delta should be positive", meta.barDelta > 0.0)
        assertTrue("Prev delta should be negative", meta.prevDelta < 0.0)
        assertTrue(
            "Display reasons should strip internal metadata tag",
            WhaleOrderflowDetectorShared.displayReasons(sig).none { it.startsWith("[WHALE_META|") }
        )
    }

    @Test
    fun exactTickFootprintIsPreferredAndFlagsEstimatedFalse() {
        val candles = mutableListOf<Candle>()
        for (i in 0 until 21) {
            val base = 100.0 - i * 0.2
            candles += candleAt(
                idx = i,
                open = base + 0.1,
                high = base + 0.3,
                low = base - 0.3,
                close = base - 0.1,
                volume = 5_000.0,
                delta = -1_500.0
            )
        }
        val flipTs = baseEpochMillis + 21 * barMs
        candles += candleAt(
            idx = 21,
            open = 95.8,
            high = 97.6,
            low = 94.8,
            close = 97.4,
            volume = 12_000.0
        )

        val pHigh = BigDecimal("97.50")
        val pMid = BigDecimal("96.50")
        val pWhale = BigDecimal("95.50")
        val pLow = BigDecimal("95.00")
        val exactFp = FootprintBar(
            barStartMillis = flipTs,
            priceStep = BigDecimal("0.50"),
            bidVolumeByPrice = mapOf(
                pHigh to 400.0,
                pMid to 600.0,
                pWhale to 900.0,
                pLow to 300.0
            ),
            askVolumeByPrice = mapOf(
                pHigh to 1_100.0,
                pMid to 1_600.0,
                pWhale to 6_400.0,
                pLow to 700.0
            ),
            totalBidVolume = 2_200.0,
            totalAskVolume = 9_800.0,
            delta = 7_600.0,
            cumulativeDelta = 7_600.0,
            pocPrice = pWhale,
            isAggressorEstimated = false
        )

        val analysis = WhalePivotDeltaFlipEngine.evaluate(
            candles = candles,
            footprintBars = listOf(exactFp),
            segment = MarketSegment.CRYPTO
        )

        val lastBar = analysis.latestBar
        assertNotNull(lastBar)
        assertFalse("Exact tick footprint bar must NOT be flagged estimated", lastBar!!.isEstimated)
        assertEquals(7_600.0, lastBar.barDelta, 0.01)
        assertEquals(95.50, lastBar.whaleClusterPrice ?: 0.0, 0.01)

        val sig = analysis.signals.lastOrNull { it.barIndex == 21 }
        assertNotNull("Expected Whale Pivot signal on exact footprint bar", sig)
        assertEquals(WhaleOrderflowKind.WHALE_PIVOT, sig!!.kind)
        assertFalse("Exact tick signal must have isEstimated = false", sig.isEstimated)
    }

    @Test
    fun psychologicalLevelsAndWhaleFootprintScopeBehaveConsistently() {
        // India index ~24,360 -> 24,500
        assertEquals(
            24_500.0,
            WhalePivotDeltaFlipEngine.nextPsychologicalLevel(24_360.0, direction = 1, minDistance = 80.0),
            0.001
        )
        // Mid-cap stock ~575 -> 600
        assertEquals(
            600.0,
            WhalePivotDeltaFlipEngine.nextPsychologicalLevel(575.0, direction = 1, minDistance = 12.0),
            0.001
        )
        // Forex ~1.0840 -> below 1.0800
        val fxTarget = WhalePivotDeltaFlipEngine.nextPsychologicalLevel(1.0840, direction = -1, minDistance = 0.0030)
        assertTrue("Forex short target must be below entry ($fxTarget)", fxTarget <= 1.0810 && fxTarget > 1.0)

        // WhaleFootprintSetupScope key isolation & display normalization
        val key = WhaleFootprintSetupScope.trackerKey("nifty")
        assertEquals("WHALEFP:NIFTY", key)
        assertEquals("NIFTY", WhaleFootprintSetupScope.displaySymbol(key))

        val tracked = TrackedSetup(
            id = "test-1",
            symbol = key,
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "WHALE PIVOT BUY 15m",
            trigger = 24_350.0,
            stop = 24_300.0,
            initialStop = 24_300.0,
            target1 = 24_450.0,
            target2 = 24_525.0,
            target3 = 24_600.0,
            status = SetupStatus.WAITING,
            armedAtMillis = baseEpochMillis,
            entryType = EntryType.STOP
        )
        assertTrue(WhaleFootprintSetupScope.isWhaleFootprintSetup(tracked))
        assertEquals("NIFTY", WhaleFootprintSetupScope.normalizeForDisplay(tracked).symbol)

        // Detector sanity check via WhalePivotPatternDetector
        val detector = WhalePivotPatternDetector()
        assertEquals(PatternType.WHALE_PIVOT, detector.patternType)
        assertTrue(WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(PatternType.WHALE_PIVOT))
        assertTrue(WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(PatternType.DELTA_FLIP))
        assertFalse(WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(PatternType.LIQUIDITY_DELTA_HTF))
    }

    @Test
    fun rapidCumulativeDeltaFlipAndKillZonesAndFailedAbsorptionTriggerCorrectly() {
        val candles = mutableListOf<Candle>()
        // Day 1 (previous session) so PDH/PDL populate cleanly.
        val prevDayStart = baseEpochMillis - 24L * 60L * 60L * 1000L
        for (i in 0 until 6) {
            candles += Candle(
                timestamp = Instant.ofEpochMilli(prevDayStart + i * barMs),
                open = 24_520.0,
                high = 24_600.0,
                low = 24_400.0,
                close = 24_500.0,
                volume = 10_000.0,
                delta = 500.0
            )
        }
        // Day 2: 14 bars with negative cumulative delta drifting down toward PDL (24,400).
        for (i in 0 until 14) {
            val base = 24_480.0 - i * 4.5
            candles += candleAt(
                idx = i,
                open = base + 2.0,
                high = base + 5.0,
                low = base - 5.0,
                close = base - 2.0,
                volume = 10_000.0,
                delta = -1_800.0
            )
        }
        // Bar 20 (idx 14 on Day 2): massive rapid Cumulative Delta Flip across zero with lower-wick absorption sweeping PDL 24,400!
        candles += candleAt(
            idx = 14,
            open = 24_424.0,
            high = 24_465.0,
            low = 24_396.0,
            close = 24_462.0,
            volume = 48_000.0,
            delta = 36_000.0
        )

        val analysis = WhalePivotDeltaFlipEngine.evaluate(
            candles = candles,
            segment = MarketSegment.NSE
        )

        assertEquals(24_600.0, analysis.killZones.pdh ?: 0.0, 0.01)
        assertEquals(24_400.0, analysis.killZones.pdl ?: 0.0, 0.01)
        assertNotNull("Session VWAP should be computed", analysis.killZones.sessionVwap)
        assertTrue("Rapid CVD Flip should be detected", analysis.cvdFlipCount >= 1)

        val latest = analysis.latestSignal
        assertNotNull(latest)
        latest!!
        assertTrue("Signal must flag isCvdFlip", latest.isCvdFlip)
        assertEquals("PDL Sweep", latest.killZoneLabel)

        // Now add a breakdown follow-up bar closing below the absorption wick with negative delta -> Failed Absorption!
        candles += candleAt(
            idx = 15,
            open = 24_460.0,
            high = 24_462.0,
            low = 24_370.0,
            close = 24_378.0,
            volume = 40_000.0,
            delta = -24_000.0
        )
        val afterFail = WhalePivotDeltaFlipEngine.evaluate(
            candles = candles,
            segment = MarketSegment.NSE
        )
        assertNotNull("Expected failed absorption / early exit warning", afterFail.failedAbsorptionWarning)
        assertTrue(afterFail.failedAbsorptionWarning!!.contains("FAILED BUY ABSORPTION"))

        // Multi-market calibration & mobile backoff sanity checks
        val nifty5m = WhalePivotDeltaFlipEngine.calibrationFor("NIFTY", MarketSegment.NSE, Timeframe.M5)
        assertEquals(50, nifty5m.ticksPerRow)
        assertEquals(5.0, nifty5m.pointStep, 0.001)

        val sensex5m = WhalePivotDeltaFlipEngine.calibrationFor("SENSEX", MarketSegment.BSE, Timeframe.M5)
        assertEquals(300, sensex5m.ticksPerRow)
        assertEquals(15.0, sensex5m.pointStep, 0.001)

        val finnifty5m = WhalePivotDeltaFlipEngine.calibrationFor("FINNIFTY", MarketSegment.NSE, Timeframe.M5)
        assertEquals("FINNIFTY", finnifty5m.instrumentLabel)
        assertEquals(50, finnifty5m.ticksPerRow)

        val midcp5m = WhalePivotDeltaFlipEngine.calibrationFor("MIDCPNIFTY", MarketSegment.NSE, Timeframe.M5)
        assertEquals("MIDCPNIFTY", midcp5m.instrumentLabel)
        assertEquals(2.5, midcp5m.pointStep, 0.001)

        val bankex5m = WhalePivotDeltaFlipEngine.calibrationFor("BANKEX", MarketSegment.BSE, Timeframe.M5)
        assertEquals("BANKEX", bankex5m.instrumentLabel)
        assertEquals(10.0, bankex5m.pointStep, 0.001)

        val usdinr5m = WhalePivotDeltaFlipEngine.calibrationFor("USDINR", MarketSegment.FOREX, Timeframe.M5)
        assertEquals("NSE CDS", usdinr5m.instrumentLabel)
        assertEquals(0.025, usdinr5m.pointStep, 0.0001)

        val backoff = com.example.data.feed.live.BackoffStrategy()
        assertTrue("Mobile WebSocket backoff must stay capped at <= 30s", backoff.nextDelayMs(10) <= 30_000L)
    }
}
