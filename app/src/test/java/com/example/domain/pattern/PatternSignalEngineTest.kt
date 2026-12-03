package com.example.domain.pattern

import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.pattern.PatternSignalService
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PatternSignalEngineTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")

    private fun candleAtBar(barOffset: Int, tf: Timeframe = Timeframe.M30): Candle =
        Candle(
            timestamp = baseEpoch.plusMillis(barOffset * tf.durationMillis),
            open = 100.0,
            high = 105.0,
            low = 98.0,
            close = 104.0,
            volume = 10_000.0
        )

    private fun stubDetector(
        type: PatternType = PatternType.CZC,
        supported: Set<Timeframe> = setOf(Timeframe.M30),
        side: TradeSide = TradeSide.LONG,
        isSecondEntry: Boolean = false,
        onDetect: (() -> Unit)? = null
    ): PatternDetector = object : PatternDetector {
        override val patternType: PatternType = type
        override val supportedTimeframes: Set<Timeframe> = supported

        override fun detect(context: PatternDetectionContext): PatternDetectionResult {
            onDetect?.invoke()
            val last = context.closedCandles.last()
            val ts = last.timestamp.toEpochMilli()
            val zone = PatternZone(
                id = "${type.name}_${context.symbol}_${context.timeframe.name}_${side.name}_Z1",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = type,
                side = side,
                high = 105.0,
                low = 98.0,
                startTimeMillis = ts - context.timeframe.durationMillis * 4,
                endTimeMillis = ts,
                label = "${type.shortLabel} Zone",
                colorHex = if (side == TradeSide.LONG) "#26A69A" else "#EF5350"
            )
            val signal = PatternSignal(
                id = "${type.name}_${context.symbol}_${context.timeframe.name}_${side.name}_${ts}_${if (isSecondEntry) "E2" else "E1"}",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = type,
                side = side,
                barIndex = context.closedCandles.lastIndex,
                signalTimestampMillis = ts,
                entryPrice = last.close,
                stopLoss = if (side == TradeSide.LONG) 97.0 else 111.0,
                target1 = if (side == TradeSide.LONG) 118.0 else 90.0,
                target2 = if (side == TradeSide.LONG) 125.0 else 83.0,
                riskDistance = 7.0,
                riskPercent = 6.73,
                confidenceScore = 80,
                isSecondEntry = isSecondEntry,
                zone = zone,
                reasons = listOf("Stub trigger")
            )
            return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
        }
    }

    @Test
    fun feedHealthGate_skipsDelayedAndFeedLostAndRunsOnLive() = runBlocking {
        var currentHealth = PatternFeedHealth.FEED_LOST
        var detectorInvocations = 0
        val store = InMemoryPatternSignalStore()
        val engine = PatternSignalEngine(
            store = store,
            feedHealthProvider = { currentHealth },
            detectors = listOf(stubDetector(onDetect = { detectorInvocations++ }))
        )

        val batch = ClosedCandleBatch(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M30,
            closedCandles = listOf(candleAtBar(0))
        )

        // 1. FEED_LOST -> skipped
        val lostOutcome = engine.processClosedBatch(batch)
        assertTrue(lostOutcome.skippedByFeedHealth)
        assertEquals(PatternFeedHealth.FEED_LOST, lostOutcome.feedHealth)
        assertEquals(0, detectorInvocations)
        assertNotNull(engine.lastSkippedReason.value)

        // 2. DELAYED -> skipped
        currentHealth = PatternFeedHealth.DELAYED
        val delayedOutcome = engine.processClosedBatch(batch)
        assertTrue(delayedOutcome.skippedByFeedHealth)
        assertEquals(PatternFeedHealth.DELAYED, delayedOutcome.feedHealth)
        assertEquals(0, detectorInvocations)

        // 3. LIVE -> executes, persists, and streams
        currentHealth = PatternFeedHealth.LIVE
        val liveOutcome = engine.processClosedBatch(batch)
        assertFalse(liveOutcome.skippedByFeedHealth)
        assertEquals(1, detectorInvocations)
        assertEquals(1, liveOutcome.emittedSignals.size)
        assertEquals(1, engine.signals.first().size)
        assertEquals(1, engine.observeZones("NIFTY", Timeframe.M30).first().size)
    }

    @Test
    fun deduplication_suppressesWithin3BarsAndAllowsAfter3BarsElapsed() = runBlocking {
        val store = InMemoryPatternSignalStore()
        val engine = PatternSignalEngine(
            store = store,
            feedHealthProvider = { PatternFeedHealth.LIVE },
            detectors = listOf(stubDetector(type = PatternType.BLOCK, side = TradeSide.LONG)),
            config = PatternSignalEngineConfig(dedupWindowBars = 3)
        )

        fun batchAt(bar: Int) = ClosedCandleBatch(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M30,
            closedCandles = listOf(candleAtBar(bar))
        )

        // Bar 0 -> accepted
        val b0 = engine.processClosedBatch(batchAt(0))
        assertEquals(1, b0.emittedSignals.size)
        assertEquals(0, b0.deduplicatedCount)

        // Bar +1 -> suppressed (within 3 bars)
        val b1 = engine.processClosedBatch(batchAt(1))
        assertEquals(0, b1.emittedSignals.size)
        assertEquals(1, b1.deduplicatedCount)

        // Bar +2 -> suppressed (within 3 bars)
        val b2 = engine.processClosedBatch(batchAt(2))
        assertEquals(0, b2.emittedSignals.size)
        assertEquals(1, b2.deduplicatedCount)

        // Bar +3 -> allowed (3 full bars elapsed)
        val b3 = engine.processClosedBatch(batchAt(3))
        assertEquals(1, b3.emittedSignals.size)
        assertEquals(0, b3.deduplicatedCount)

        assertEquals(2, engine.signals.first().size)
    }

    @Test
    fun deduplication_doesNotBlockSecondEntryOrSurvivesRestartViaStore() = runBlocking {
        val sharedStore = InMemoryPatternSignalStore()
        val firstEntryEngine = PatternSignalEngine(
            store = sharedStore,
            feedHealthProvider = { PatternFeedHealth.LIVE },
            detectors = listOf(
                stubDetector(type = PatternType.CZC, side = TradeSide.LONG, isSecondEntry = false)
            )
        )

        // Emit E1 at bar 0
        val e1 = firstEntryEngine.processClosedBatch(
            ClosedCandleBatch("GOLDM", MarketSegment.MCX, Timeframe.M30, listOf(candleAtBar(0)))
        )
        assertEquals(1, e1.emittedSignals.size)

        // Restart engine with same store: repeating E1 at bar +1 must still be deduped via store!
        val restartedEngine = PatternSignalEngine(
            store = sharedStore,
            feedHealthProvider = { PatternFeedHealth.LIVE },
            detectors = listOf(
                stubDetector(type = PatternType.CZC, side = TradeSide.LONG, isSecondEntry = false),
                stubDetector(type = PatternType.CZC, side = TradeSide.LONG, isSecondEntry = true)
            )
        )

        val nextBar = restartedEngine.processClosedBatch(
            ClosedCandleBatch("GOLDM", MarketSegment.MCX, Timeframe.M30, listOf(candleAtBar(1)))
        )
        assertEquals("E1 must be deduped, E2 must be emitted", 1, nextBar.emittedSignals.size)
        assertTrue(nextBar.emittedSignals.first().isSecondEntry)
        assertEquals(1, nextBar.deduplicatedCount)
    }

    @Test
    fun start_subscribesToClosedCandleFlowAndStreamsPersistedSignals() = runBlocking {
        val store = InMemoryPatternSignalStore()
        val engine = PatternSignalEngine(
            store = store,
            feedHealthProvider = { PatternFeedHealth.LIVE },
            detectors = listOf(stubDetector(type = PatternType.KL_STRATEGY, side = TradeSide.SHORT))
        )

        val stream = MutableSharedFlow<ClosedCandleBatch>(replay = 1)
        val job = engine.start(this, stream)

        stream.emit(
            ClosedCandleBatch(
                symbol = "BTCUSDT",
                segment = MarketSegment.CRYPTO,
                timeframe = Timeframe.M30,
                closedCandles = listOf(candleAtBar(0))
            )
        )

        val emitted = engine.signals.first { it.isNotEmpty() }
        assertEquals(1, emitted.size)
        assertEquals("BTCUSDT", emitted.first().symbol)
        assertEquals(PatternType.KL_STRATEGY, emitted.first().patternType)
        job.cancel()
    }

    @Test
    fun badgeMapping_mapsSegmentBadgeModesToPatternFeedHealth() {
        assertEquals(PatternFeedHealth.LIVE, PatternSignalService.mapBadgeToHealth(SegmentBadgeMode.LIVE))
        assertEquals(PatternFeedHealth.SIMULATED, PatternSignalService.mapBadgeToHealth(SegmentBadgeMode.SIMULATED))
        assertEquals(PatternFeedHealth.DELAYED, PatternSignalService.mapBadgeToHealth(SegmentBadgeMode.DELAYED))
        assertEquals(PatternFeedHealth.FEED_LOST, PatternSignalService.mapBadgeToHealth(SegmentBadgeMode.SUSPENDED))
    }
}
