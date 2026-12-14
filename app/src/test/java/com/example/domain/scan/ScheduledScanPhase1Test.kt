package com.example.domain.scan

import com.example.data.scan.ScheduledScanRunner
import com.example.data.score.OptionScoreService
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.InstrumentRiskProfile
import com.example.domain.pattern.MicroSLCalculator
import com.example.domain.pattern.MicroSLRequest
import com.example.domain.pattern.TradeSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Phase 1 of the options-dashboard port: the scan universe, the scan clock, and the per-instrument
 * ATR levels that now carry a third target.
 */
class ScheduledScanPhase1Test {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun istMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ist).toInstant().toEpochMilli()

    // ------------------------------------------------------------------ scan universe

    @Test
    fun `an empty watchlist still scans the indices and the NIFTY 50`() {
        val universe = ScanUniverse.resolve(emptyList())

        assertTrue("indices must always be scanned", universe.containsAll(ScanUniverse.CORE_INDICES))
        assertTrue("the large-cap seed must always be scanned", universe.containsAll(ScanUniverse.LARGE_CAP_SEED))
        assertTrue("RELIANCE is a NIFTY 50 constituent", "RELIANCE" in universe)
        assertTrue(ScanUniverse.isAlwaysOn("reliance"))
        assertFalse("a non-constituent is not always-on", ScanUniverse.isAlwaysOn("SUZLON"))
    }

    @Test
    fun `watchlist symbols are added once, whatever their case`() {
        val universe = ScanUniverse.resolve(listOf("suzlon", "SUZLON", "Reliance", "  IDEA  "))

        assertEquals("SUZLON must not be duplicated", 1, universe.count { it == "SUZLON" })
        assertEquals("RELIANCE is already in the core", 1, universe.count { it == "RELIANCE" })
        assertTrue("IDEA" in universe)
        assertEquals("symbols are canonicalised", universe, universe.map { it.trim().uppercase() })
    }

    @Test
    fun `every slice carries the indices and the equity tail rotates through`() {
        val universe = ScanUniverse.resolve(listOf("SUZLON"))
        val perCycle = 12

        val seen = mutableSetOf<String>()
        val cycles = (universe.size / perCycle) + 2
        for (cycle in 0 until cycles) {
            val slice = ScanUniverse.slice(universe, cycle.toLong(), perCycle)
            assertTrue(
                "cycle $cycle must still carry every index",
                slice.containsAll(ScanUniverse.CORE_INDICES)
            )
            assertTrue(
                "cycle $cycle is capped at indices plus the per-cycle equities",
                slice.size <= ScanUniverse.CORE_INDICES.size + perCycle
            )
            seen += slice
        }
        assertEquals("rotation must reach every symbol", universe.toSet(), seen)
    }

    @Test
    fun `the constituent list is clean even though it needs reconciling`() {
        val names = ScanUniverse.LARGE_CAP_SEED
        assertEquals("no duplicate constituents", names.size, names.toSet().size)
        assertEquals("names are already canonical", names, names.map { ScanUniverse.canonical(it) })
        assertTrue("the list is populated", names.size > 40)
    }

    @Test
    fun `segments default by where the underlying trades`() {
        assertEquals(MarketSegment.BSE, ScanUniverse.defaultSegment("SENSEX"))
        assertEquals(MarketSegment.BSE, ScanUniverse.defaultSegment("BANKEX"))
        assertEquals(MarketSegment.NSE, ScanUniverse.defaultSegment("NIFTY"))
        assertEquals(MarketSegment.NSE, ScanUniverse.defaultSegment("RELIANCE"))
    }

    // ------------------------------------------------------------------ scan clock

    @Test
    fun `scans run during the India session and stand down at the weekend`() {
        // Wednesday 11:00 IST: NSE, BSE and MCX are all trading.
        val midSession = istMillis(2026, 11, 18, 11, 0)
        assertTrue(ScanSchedule.shouldScan(midSession))
        assertTrue(MarketSegment.NSE in ScanSchedule.openSegments(midSession))
        assertTrue(ScanSchedule.statusLabel(midSession)!!.startsWith("Scanning"))

        // Sunday 10:00 IST: nothing scheduled is open, including FX and US.
        val sunday = istMillis(2026, 11, 22, 10, 0)
        assertFalse(ScanSchedule.shouldScan(sunday))
        assertEquals(emptyList<MarketSegment>(), ScanSchedule.openSegments(sunday))
        assertEquals(null, ScanSchedule.statusLabel(sunday))
    }

    @Test
    fun `crypto is never scheduled because its socket already drives it`() {
        assertFalse(MarketSegment.CRYPTO in ScanSchedule.SCHEDULED_SEGMENTS)
    }

    @Test
    fun `ticks align to the wall clock so stored runs are evenly spaced`() {
        val period = ScanSchedule.CADENCE_MINUTES * 60_000L
        for (offsetSeconds in listOf(0L, 1L, 59L, 60L, 149L, 299L)) {
            val now = istMillis(2026, 11, 18, 11, 0) + offsetSeconds * 1000L
            val wait = ScanSchedule.millisUntilNextTick(now)
            assertTrue("wait must be positive", wait > 0L)
            assertTrue("wait never exceeds one period", wait <= period)
            assertEquals("the next tick lands on a period boundary", 0L, (now + wait).mod(period))
        }
    }

    // ------------------------------------------------------------------ ATR levels

    @Test
    fun `the runner target sits one R beyond T2`() {
        val result = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.LONG,
                entryPrice = 1000.0,
                structureExtreme = 990.0,
                atr = 10.0,
                profile = InstrumentRiskProfile.EQUITY,
                riskRewardT1 = 2.0,
                riskRewardT2 = 3.0,
                riskRewardT3 = 4.0
            )
        )
        val r = result.riskDistance
        assertEquals(result.entryPrice + 2.0 * r, result.target1, 1e-9)
        assertEquals(result.entryPrice + 3.0 * r, result.target2, 1e-9)
        assertEquals(result.entryPrice + 4.0 * r, result.target3, 1e-9)
        assertTrue("T3 must sit beyond T2 on a long", result.target3 > result.target2)
    }

    @Test
    fun `short targets step down and never go negative`() {
        val result = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.SHORT,
                entryPrice = 1000.0,
                structureExtreme = 1010.0,
                atr = 10.0,
                riskRewardT1 = 2.0,
                riskRewardT2 = 3.0,
                riskRewardT3 = 4.0
            )
        )
        assertTrue(result.target1 < result.entryPrice)
        assertTrue(result.target2 < result.target1)
        assertTrue("T3 must sit beyond T2 on a short", result.target3 < result.target2)
        assertTrue("prices stay positive", result.target3 > 0.0)
    }

    @Test
    fun `T3 defaults to one to four without being asked for`() {
        val result = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.LONG,
                entryPrice = 500.0,
                structureExtreme = 495.0,
                atr = 5.0
            )
        )
        assertEquals(result.entryPrice + 4.0 * result.riskDistance, result.target3, 1e-9)
    }

    @Test
    fun `the exchange decides the risk profile, not the symbol alone`() {
        assertEquals(
            InstrumentRiskProfile.MCX_COMMODITY,
            MicroSLCalculator.resolveProfile("CRUDEOIL", MarketSegment.MCX)
        )
        assertEquals(
            "bullion keeps its own profile on MCX",
            InstrumentRiskProfile.GOLD,
            MicroSLCalculator.resolveProfile("GOLDM", MarketSegment.MCX)
        )
        assertEquals(
            InstrumentRiskProfile.FOREX,
            MicroSLCalculator.resolveProfile("EURUSD", MarketSegment.FOREX)
        )
        assertEquals(
            "spot gold is bullion, not an FX major",
            InstrumentRiskProfile.GOLD,
            MicroSLCalculator.resolveProfile("XAUUSD", MarketSegment.FOREX)
        )
        assertEquals(
            InstrumentRiskProfile.US_EQUITY,
            MicroSLCalculator.resolveProfile("AAPL", MarketSegment.US_STOCK)
        )
        assertEquals(
            InstrumentRiskProfile.INDEX,
            MicroSLCalculator.resolveProfile("NIFTY", MarketSegment.NSE)
        )
        assertEquals(
            InstrumentRiskProfile.EQUITY,
            MicroSLCalculator.resolveProfile("RELIANCE", MarketSegment.NSE)
        )
        assertEquals(
            InstrumentRiskProfile.BTC_CRYPTO,
            MicroSLCalculator.resolveProfile("BTCUSDT", MarketSegment.CRYPTO)
        )
        assertEquals(
            "an unknown exchange falls back to the symbol-only rules",
            MicroSLCalculator.resolveProfile("RELIANCE"),
            MicroSLCalculator.resolveProfile("RELIANCE", null)
        )
    }

    @Test
    fun `an FX stop is not forced wide by an equity percentage floor`() {
        // EURUSD at 1.0550 with a 0.0008 ATR. The equity floor of 0.12% would demand a 0.00127
        // stop, more than 1.5x the instrument's entire average range; the FX profile lands at
        // 0.00042, which is three times inside that floor.
        val fx = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.LONG,
                entryPrice = 1.0550,
                structureExtreme = 1.0548,
                atr = 0.0008,
                profile = InstrumentRiskProfile.FOREX
            )
        )
        val equityFloor = 1.0550 * InstrumentRiskProfile.EQUITY.minRiskPct
        assertTrue(
            "FX risk ${fx.riskDistance} must not be dragged up to the equity floor $equityFloor",
            fx.riskDistance < equityFloor
        )
        assertTrue("the stop still sits below the entry", fx.stopLoss < fx.entryPrice)
    }

    // --- Stored chain-score freshness -------------------------------------------------------

    private fun storedScore(
        underlying: String,
        ageMinutes: Long,
        nowMillis: Long,
        breakdown: String = "pcr +0.80 · walls +0.70 · oi_flow +0.60"
    ): OptionScoreService.StoredScore = OptionScoreService.StoredScore(
        underlying = underlying,
        expiry = "26DEC2026",
        score = 62,
        label = "Bullish",
        strength = 71,
        pcr = 1.24,
        support = 24_800.0,
        resistance = 25_400.0,
        maxPain = 25_000.0,
        spot = 25_100.0,
        daysToExpiry = 4,
        strikeStep = 50.0,
        expectedMove = 240.0,
        breakdown = breakdown,
        missingFactors = emptyList(),
        updatedAtMillis = nowMillis - ageMinutes * 60_000L
    )

    @Test
    fun `stored chain scores past the staleness cutoff are dropped before anything arms off them`() {
        val now = istMillis(2026, 12, 9, 12, 0)
        val fresh = ScheduledScanRunner.freshOnly(
            scores = listOf(
                storedScore("NIFTY", ageMinutes = 2, nowMillis = now),
                storedScore("BANKNIFTY", ageMinutes = 19, nowMillis = now),
                // 21 minutes is past StoredScore.isStale's four-cycle default, and a rotated-out
                // stock sits here for most of the day: the tail needs ~22 cycles to come round.
                storedScore("RELIANCE", ageMinutes = 21, nowMillis = now),
                // Friday's row read on Monday, which is what an unpruned table hands back.
                storedScore("TCS", ageMinutes = 3L * 24L * 60L, nowMillis = now)
            ),
            nowMillis = now
        )

        assertEquals(setOf("NIFTY", "BANKNIFTY"), fresh.keys)
        assertFalse("a rotated-out stock must not keep arming tiers", fresh.containsKey("RELIANCE"))
        assertFalse("Friday's chain must not arm a setup on Monday", fresh.containsKey("TCS"))
    }

    @Test
    fun `a surviving stored score keeps its factor votes so tier gates can read the panel`() {
        val now = istMillis(2026, 12, 9, 12, 0)
        val fresh = ScheduledScanRunner.freshOnly(listOf(storedScore("NIFTY", 1, now)), now)
        val read = fresh.getValue("NIFTY")

        // Votes are reconstructed from the persisted breakdown; without them every factor-level
        // gate (ChainSniper's three-opinionated-factors rule, for one) declines on stored rows.
        assertEquals(3, read.votes.size)
        assertEquals(0.80, read.votes.getValue("pcr"), 1e-9)
        assertEquals(0.60, read.votes.getValue("oi_flow"), 1e-9)
    }

    @Test
    fun `a stored score whose breakdown cannot be parsed survives with no votes rather than bad ones`() {
        val now = istMillis(2026, 12, 9, 12, 0)
        val fresh = ScheduledScanRunner.freshOnly(
            listOf(storedScore("NIFTY", 1, now, breakdown = "")),
            now
        )
        assertTrue(fresh.getValue("NIFTY").votes.isEmpty())
    }

    @Test
    fun `mcx evening hours still refresh Indian option chains after NSE and BSE close`() {
        // 18:30 IST on a weekday: NSE & BSE are closed, MCX is open
        val eveningIst = istMillis(2026, 12, 9, 18, 30)
        val open = ScanSchedule.openSegments(eveningIst).toSet()
        assertFalse(MarketSegment.NSE in open)
        assertFalse(MarketSegment.BSE in open)
        assertTrue(MarketSegment.MCX in open)
        assertTrue(
            "MCX evening session must refresh MCX option chains",
            ScheduledScanRunner.shouldRefreshIndianOptionChains(open)
        )
        assertFalse(
            "Forex/US-only hours must not refresh Indian option chains",
            ScheduledScanRunner.shouldRefreshIndianOptionChains(setOf(MarketSegment.FOREX, MarketSegment.US_STOCK))
        )
    }

    @Test
    fun `swing armCutoff clamps at LocalTime MAX on 24h CRYPTO and FOREX sessions instead of wrapping past midnight`() {
        val swingPolicy = com.example.domain.score.TierPolicies[com.example.domain.score.SetupTier.SWING]
        val cryptoClose = com.example.domain.analysis.SessionCalendar.sessionClose(MarketSegment.CRYPTO)
        val cryptoCutoff = swingPolicy.armCutoff(cryptoClose)
        assertEquals(java.time.LocalTime.MAX, cryptoCutoff)
        assertTrue(
            "Midday UTC must be strictly before CRYPTO SWING armCutoff",
            java.time.LocalTime.of(12, 0) < cryptoCutoff
        )

        val nseClose = com.example.domain.analysis.SessionCalendar.sessionClose(MarketSegment.NSE)
        assertEquals(java.time.LocalTime.of(15, 31), swingPolicy.armCutoff(nseClose))
    }

    @Test
    fun `mergeActiveSignals lets a newer bar direction supersede a stale older bar opposing signal`() {
        val now = istMillis(2026, 12, 9, 12, 0)
        val olderBarLong = com.example.domain.pattern.PatternSignal(
            id = "old_long",
            symbol = "BTCUSDT",
            segment = MarketSegment.CRYPTO,
            timeframe = com.example.domain.signal.Timeframe.M30,
            patternType = com.example.domain.pattern.PatternType.KL_STRATEGY,
            side = com.example.domain.pattern.TradeSide.LONG,
            entryPrice = 90_000.0,
            stopLoss = 89_500.0,
            target1 = 91_000.0,
            target2 = 92_000.0,
            target3 = 93_000.0,
            riskDistance = 500.0,
            riskPercent = 0.56,
            confidenceScore = 80,
            signalTimestampMillis = now - 30L * 60_000L,
            barIndex = 42
        )
        val newerBarShort = olderBarLong.copy(
            id = "new_short",
            side = com.example.domain.pattern.TradeSide.SHORT,
            stopLoss = 90_500.0,
            target1 = 89_000.0,
            target2 = 88_000.0,
            target3 = 87_000.0,
            signalTimestampMillis = now - 2L * 60_000L
        )

        val merged = ScheduledScanRunner.mergeActiveSignals(
            freshlyEmitted = listOf(newerBarShort),
            stored = listOf(olderBarLong),
            segment = MarketSegment.CRYPTO,
            nowMillis = now
        )
        assertEquals(1, merged.size)
        assertEquals(com.example.domain.pattern.TradeSide.SHORT, merged.single().side)

        val proposals = com.example.domain.score.SetupProposals.fromSignals(merged)
        assertEquals(
            -1,
            proposals[com.example.domain.score.SetupTier.INTRADAY]?.direction
        )

        // Same-bar contradiction must still be preserved so SetupProposals drops the tier.
        val sameBarLong = olderBarLong.copy(signalTimestampMillis = newerBarShort.signalTimestampMillis)
        val conflicting = ScheduledScanRunner.mergeActiveSignals(
            freshlyEmitted = listOf(newerBarShort, sameBarLong),
            stored = emptyList(),
            segment = MarketSegment.CRYPTO,
            nowMillis = now
        )
        assertEquals(2, conflicting.size)
        assertEquals(
            null,
            com.example.domain.score.SetupProposals.fromSignals(conflicting)[com.example.domain.score.SetupTier.INTRADAY]
        )
    }
}
