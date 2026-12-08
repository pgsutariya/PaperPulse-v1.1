package com.example.ui.screens.setups

import com.example.data.scan.ScheduledScanRunner
import com.example.data.score.OptionScoreService
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.TrackedSetup
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneId

class SetupSignalsBridgeTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    @Test
    fun mergeActiveSignals_retainsFreshSameSessionStoredSignalsAndDropsStale() {
        val now = ZonedDateTime.of(2026, 12, 8, 11, 0, 0, 0, ist).toInstant().toEpochMilli()
        val fresh15m = sampleSignal(
            id = "fresh_15m",
            symbol = "RELIANCE",
            timeframe = Timeframe.M15,
            timestampMillis = now - 10 * 60_000L
        )
        val stale15m = sampleSignal(
            id = "stale_15m",
            symbol = "RELIANCE",
            timeframe = Timeframe.M15,
            patternType = PatternType.CZC,
            timestampMillis = now - 90 * 60_000L
        )
        val yesterday1h = sampleSignal(
            id = "prev_day_1h",
            symbol = "RELIANCE",
            timeframe = Timeframe.H1,
            patternType = PatternType.BLOCK,
            timestampMillis = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, ist).toInstant().toEpochMilli()
        )

        val merged = ScheduledScanRunner.mergeActiveSignals(
            freshlyEmitted = emptyList(),
            stored = listOf(fresh15m, stale15m, yesterday1h),
            segment = MarketSegment.NSE,
            nowMillis = now
        )

        assertEquals(1, merged.size)
        assertEquals("fresh_15m", merged.first().id)
    }

    @Test
    fun buildSetupSignals_combinesSniperAndPatternSignalsWithChainConfluenceAndTrackerStatus() {
        val now = ZonedDateTime.of(2026, 12, 8, 11, 15, 0, 0, ist).toInstant().toEpochMilli()
        val pattern = sampleSignal(
            id = "pat_1",
            symbol = "RELIANCE",
            timeframe = Timeframe.M15,
            timestampMillis = now - 60_000L
        )
        val openIntraday = TrackedSetup(
            id = "rel-intraday",
            symbol = "RELIANCE",
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "BUY KL 15m",
            trigger = 2950.0,
            stop = 2930.0,
            initialStop = 2930.0,
            target1 = 2970.0,
            target2 = 2990.0,
            target3 = 3010.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 300_000L,
            compositeScore = 62
        )
        val openSniper = TrackedSetup(
            id = "nifty-sniper",
            symbol = "NIFTY",
            tier = SetupTier.SNIPER,
            direction = 1,
            label = "BUY put wall 24500",
            trigger = 24500.0,
            stop = 24450.0,
            initialStop = 24450.0,
            target1 = 24580.0,
            target2 = 24640.0,
            target3 = 24700.0,
            status = SetupStatus.WAITING,
            armedAtMillis = now,
            compositeScore = 55,
            strength = 78
        )
        val chainScore = OptionScoreService.StoredScore(
            underlying = "RELIANCE",
            expiry = "2026-12-31",
            score = 62,
            label = "BULLISH",
            strength = 76,
            pcr = 1.24,
            support = 2900.0,
            resistance = 3020.0,
            maxPain = 2960.0,
            spot = 2955.0,
            daysToExpiry = 12,
            strikeStep = 20.0,
            expectedMove = 90.0,
            breakdown = "",
            missingFactors = emptyList(),
            updatedAtMillis = now
        )

        val items = SetupsViewModel.buildSetupSignals(
            patternSignals = listOf(pattern),
            openSetups = listOf(openIntraday, openSniper),
            scores = listOf(chainScore)
        )

        assertEquals(2, items.size)
        val sniperItem = items.first { it.isSniper }
        assertEquals(SetupTier.SNIPER, sniperItem.tier)
        assertEquals(SetupStatus.WAITING, sniperItem.trackedStatus)

        val patternItem = items.first { !it.isSniper }
        assertEquals(SetupTier.INTRADAY, patternItem.tier)
        assertEquals(SetupStatus.ACTIVE, patternItem.trackedStatus)
        assertEquals(62, patternItem.chainScore)
        assertTrue(patternItem.chainAgreement == true)
    }

    private fun sampleSignal(
        id: String,
        symbol: String,
        timeframe: Timeframe,
        patternType: PatternType = PatternType.KL_STRATEGY,
        timestampMillis: Long
    ) = PatternSignal(
        id = id,
        symbol = symbol,
        segment = MarketSegment.NSE,
        timeframe = timeframe,
        patternType = patternType,
        side = TradeSide.LONG,
        barIndex = 42,
        signalTimestampMillis = timestampMillis,
        entryPrice = 2950.0,
        stopLoss = 2930.0,
        target1 = 2970.0,
        target2 = 2990.0,
        target3 = 3010.0,
        riskDistance = 20.0,
        riskPercent = 0.68,
        confidenceScore = 82,
        reasons = listOf("Institutional key level retest")
    )
}
