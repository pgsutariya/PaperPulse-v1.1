package com.example.domain.pattern

import com.example.domain.chart.LiquidityDeltaProfilerConfig
import com.example.domain.chart.LiquidityProfilerMarket
import com.example.domain.model.MarketSegment
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.LiqDeltaSetupScope
import com.example.domain.score.SessionTimes
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupProposals
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.screens.signals.PatternSetupRouteMapper
import com.example.ui.screens.signals.computePatternSetupsPerformance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class LiquidityDeltaPatternDetectorTest {

    private fun buildSweepReversalSeries(
        timeframe: Timeframe,
        basePrice: Double,
        bullish: Boolean,
        startEpochSec: Long
    ): List<Candle> {
        val stepSec = timeframe.durationMillis / 1000L
        val candles = mutableListOf<Candle>()
        val total = 46
        val pivotIdx = 14
        val sweepIdx = total - 1
        val unit = basePrice * 0.002

        for (i in 0 until total) {
            val ts = Instant.ofEpochSecond(startEpochSec + i * stepSec)
            val c = if (bullish) {
                // Build a clean SSL pivot low at pivotIdx, hover above it, then sweep below & reject up on last bar
                when {
                    i == pivotIdx -> Candle(
                        timestamp = ts,
                        open = basePrice - 2.0 * unit,
                        high = basePrice - 1.5 * unit,
                        low = basePrice - 5.0 * unit,
                        close = basePrice - 2.2 * unit,
                        volume = 1200.0
                    )
                    i == sweepIdx -> Candle(
                        timestamp = ts,
                        open = basePrice - 3.5 * unit,
                        high = basePrice - 0.5 * unit,
                        low = basePrice - 5.8 * unit,
                        close = basePrice - 1.2 * unit,
                        volume = 950.0
                    )
                    else -> {
                        val wave = if (i < pivotIdx) {
                            (pivotIdx - i) * 0.15 * unit
                        } else {
                            (1.0 + ((i - pivotIdx) % 4) * 0.25) * unit
                        }
                        val o = basePrice + wave
                        val cl = basePrice + wave + 0.3 * unit
                        Candle(
                            timestamp = ts,
                            open = o,
                            high = maxOf(o, cl) + 0.5 * unit,
                            low = minOf(o, cl) - 0.5 * unit,
                            close = cl,
                            volume = 1000.0
                        )
                    }
                }
            } else {
                // Build a clean BSL pivot high at pivotIdx, hover below it, then sweep above & reject down on last bar
                when {
                    i == pivotIdx -> Candle(
                        timestamp = ts,
                        open = basePrice + 2.0 * unit,
                        high = basePrice + 5.0 * unit,
                        low = basePrice + 1.5 * unit,
                        close = basePrice + 2.2 * unit,
                        volume = 1200.0
                    )
                    i == sweepIdx -> Candle(
                        timestamp = ts,
                        open = basePrice + 3.5 * unit,
                        high = basePrice + 5.8 * unit,
                        low = basePrice + 0.5 * unit,
                        close = basePrice + 1.2 * unit,
                        volume = 950.0
                    )
                    else -> {
                        val wave = if (i < pivotIdx) {
                            -(pivotIdx - i) * 0.15 * unit
                        } else {
                            -(1.0 + ((i - pivotIdx) % 4) * 0.25) * unit
                        }
                        val o = basePrice + wave
                        val cl = basePrice + wave - 0.3 * unit
                        Candle(
                            timestamp = ts,
                            open = o,
                            high = maxOf(o, cl) + 0.5 * unit,
                            low = minOf(o, cl) - 0.5 * unit,
                            close = cl,
                            volume = 1000.0
                        )
                    }
                }
            }
            candles += c
        }
        return candles
    }

    @Test
    fun `detector is registered exactly once in PatternSignalEngine defaultDetectors`() {
        val registered = PatternSignalEngine.defaultDetectors()
            .filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF }
        assertEquals(1, registered.size)
        assertTrue(Timeframe.M5 in registered.first().supportedTimeframes)
        assertTrue(Timeframe.M15 in registered.first().supportedTimeframes)
        assertTrue(Timeframe.H1 in registered.first().supportedTimeframes)
        assertTrue(Timeframe.H4 in registered.first().supportedTimeframes)
        assertTrue(Timeframe.D1 in registered.first().supportedTimeframes)
    }

    @Test
    fun `detector emits coherent BUY CE signal for NIFTY SSL sweep with option strike metadata`() {
        // Wednesday 09:30 IST -> inside NSE prime window
        val ist = ZoneId.of("Asia/Kolkata")
        val startEpochSec = LocalDateTime.of(2026, 5, 6, 9, 30).atZone(ist).toEpochSecond() - 45L * 300L
        val candles = buildSweepReversalSeries(
            timeframe = Timeframe.M5,
            basePrice = 24500.0,
            bullish = true,
            startEpochSec = startEpochSec
        )
        val detector = LiquidityDeltaPatternDetector(
            config = LiquidityDeltaProfilerConfig(
                useSessionFilter = false,
                useVwapFilter = false
            )
        )
        val result = detector.detect(
            PatternDetectionContext(
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                timeframe = Timeframe.M5,
                closedCandles = candles
            )
        )

        assertTrue("Expected at least one bullish Liquidity Delta signal", result.signals.isNotEmpty())
        val sig = result.signals.last()
        assertEquals(PatternType.LIQUIDITY_DELTA_HTF, sig.patternType)
        assertEquals(TradeSide.LONG, sig.side)
        assertTrue(sig.stopLoss < sig.entryPrice)
        assertTrue(sig.target1 > sig.entryPrice)
        assertTrue(sig.target2 > sig.target1)
        assertTrue(sig.target3 > sig.target2)
        assertTrue(sig.confidenceScore in 55..97)

        val meta = LiquidityDeltaPatternDetector.parseMetadata(sig)
        assertEquals(LiquidityProfilerMarket.INDIA_INDEX, meta.marketClass)
        assertTrue(meta.usesOptionLabels)
        assertTrue(meta.tagText.startsWith("BUY CE"))
        assertTrue(meta.targetInstrumentText.contains("NIFTY"))
        assertTrue(meta.targetInstrumentText.endsWith("CE"))

        val displayReasons = LiquidityDeltaPatternDetector.displayReasons(sig)
        assertTrue(displayReasons.isNotEmpty())
        assertTrue(displayReasons.none { it.startsWith("LDMETA|") })

        // Verify T1 / T2 / T3 prefilled order routes resolve distinctly
        val r1 = PatternSetupRouteMapper.buildPrefilledOrderRoute(sig, 1)
        val r2 = PatternSetupRouteMapper.buildPrefilledOrderRoute(sig, 2)
        val r3 = PatternSetupRouteMapper.buildPrefilledOrderRoute(sig, 3)
        assertEquals("NIFTY", r1.symbol)
        assertEquals("BUY", r1.prefillSide)
        assertTrue(r1.prefillTarget != r2.prefillTarget)
        assertTrue(r2.prefillTarget != r3.prefillTarget)
    }

    @Test
    fun `detector emits coherent SHORT signal for Crypto 24x7 BSL sweep`() {
        val startEpochSec = 1_780_000_000L
        val candles = buildSweepReversalSeries(
            timeframe = Timeframe.M5,
            basePrice = 85000.0,
            bullish = false,
            startEpochSec = startEpochSec
        )
        val detector = LiquidityDeltaPatternDetector(
            config = LiquidityDeltaProfilerConfig(
                useVwapFilter = false
            )
        )
        val result = detector.detect(
            PatternDetectionContext(
                symbol = "BTCUSDT",
                segment = MarketSegment.CRYPTO,
                timeframe = Timeframe.M5,
                closedCandles = candles
            )
        )

        assertTrue("Expected bearish Crypto sweep signal", result.signals.isNotEmpty())
        val sig = result.signals.last()
        assertEquals(TradeSide.SHORT, sig.side)
        assertTrue(sig.stopLoss > sig.entryPrice)
        assertTrue(sig.target1 < sig.entryPrice)
        assertTrue(sig.target2 < sig.target1)
        assertTrue(sig.target3 < sig.target2)

        val meta = LiquidityDeltaPatternDetector.parseMetadata(sig)
        assertEquals(LiquidityProfilerMarket.CRYPTO, meta.marketClass)
        assertFalse(meta.usesOptionLabels)
        assertTrue(meta.tagText.startsWith("SHORT"))
    }

    @Test
    fun `LiqDeltaSetupScope isolates tracked setups from ChainSetupScope and regular patterns`() {
        val key = LiqDeltaSetupScope.trackerKey("nifty")
        assertEquals("LIQDELTA:NIFTY", key)
        assertEquals("NIFTY", LiqDeltaSetupScope.displaySymbol(key))

        val baseTime = 1_780_000_000_000L
        val zone = ZoneId.of("Asia/Kolkata")
        val times = SessionTimes.forSegment(MarketSegment.NSE)

        val sig = PatternSignal(
            id = "LIQUIDITY_DELTA_HTF_NIFTY_M5_LONG_$baseTime",
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            patternType = PatternType.LIQUIDITY_DELTA_HTF,
            side = TradeSide.LONG,
            barIndex = 45,
            signalTimestampMillis = baseTime,
            entryPrice = 24500.0,
            stopLoss = 24450.0,
            target1 = 24550.0,
            target2 = 24600.0,
            target3 = 24650.0,
            riskDistance = 50.0,
            riskPercent = 0.204,
            confidenceScore = 88,
            reasons = listOf(
                "BUY CE [REJ+HTF] · A+ 1H HTF Confluence",
                "LDMETA|REJ|true|1H|INDIA_INDEX|NIFTY 24500 CE|2 Lots (150 Qty)|true|BUY CE [REJ+HTF]"
            )
        )

        val proposals = SetupProposals.fromSignals(listOf(sig))
        val scalpProposal = proposals[SetupTier.SCALP]
        assertNotNull(scalpProposal)
        assertEquals("BUY CE [REJ+HTF] ${Timeframe.M5.label}", scalpProposal!!.label)

        // 1. Arm under LiqDeltaSetupScope
        var state = SetupTracker.SymbolState(symbol = key)
        val u1 = SetupTracker.update(
            state = state,
            nowMillis = baseTime,
            zone = zone,
            times = times,
            interval = SetupTracker.PriceInterval(low = 24485.0, high = 24495.0, spot = 24490.0),
            proposals = proposals
        )
        state = u1.state
        val armed = state.tiers[SetupTier.SCALP]?.open
        assertNotNull("Expected Liquidity Delta setup to arm in WAITING state", armed)
        assertEquals(SetupStatus.WAITING, armed!!.status)
        assertTrue(LiqDeltaSetupScope.isLiqDeltaSetup(armed))
        assertFalse(ChainSetupScope.isChainSetup(armed))
        assertEquals("NIFTY", LiqDeltaSetupScope.normalizeForDisplay(armed).symbol)

        // 2. Trigger into ACTIVE, then push past T1 -> AT_T1 with monotonic trailing SL, then hit T3 -> WIN
        val u2 = SetupTracker.update(
            state = state,
            nowMillis = baseTime + 60_000L,
            zone = zone,
            times = times,
            interval = SetupTracker.PriceInterval(low = 24495.0, high = 24510.0, spot = 24508.0),
            proposals = emptyMap()
        )
        state = u2.state
        val active = state.tiers[SetupTier.SCALP]?.open
        assertNotNull(active)
        assertEquals(SetupStatus.ACTIVE, active!!.status)

        val u3 = SetupTracker.update(
            state = state,
            nowMillis = baseTime + 120_000L,
            zone = zone,
            times = times,
            interval = SetupTracker.PriceInterval(low = 24505.0, high = 24570.0, spot = 24565.0),
            proposals = emptyMap()
        )
        state = u3.state
        val atT1 = state.tiers[SetupTier.SCALP]?.open
        assertNotNull(atT1)
        assertEquals(SetupStatus.AT_T1, atT1!!.status)
        assertTrue("Stop must trail at or above breakeven after T1", atT1.stop >= atT1.trigger)

        val u4 = SetupTracker.update(
            state = state,
            nowMillis = baseTime + 180_000L,
            zone = zone,
            times = times,
            interval = SetupTracker.PriceInterval(low = 24560.0, high = 24660.0, spot = 24655.0),
            proposals = emptyMap()
        )
        val closed = u4.closed.map { LiqDeltaSetupScope.normalizeForDisplay(it) }
        assertEquals(1, closed.size)
        assertEquals(SetupStatus.WIN, closed.first().status)
        assertEquals("NIFTY", closed.first().symbol)

        val tierRows = SetupBoard.tierRows(emptyList(), closed)
            .filter { it.tier != SetupTier.SNIPER && it.tier != SetupTier.HERO_ZERO }
        assertTrue(tierRows.any { it.tier == SetupTier.SCALP && it.tally.wins == 1 })

        val perf = computePatternSetupsPerformance(closed)
        assertEquals(1, perf.triggeredCount)
        assertEquals(1, perf.wins)
        assertTrue(perf.netR > 0.0)
        assertEquals("BUY CE [REJ+HTF] ${Timeframe.M5.label}", perf.byPatternLabel.first().label)
    }
}
