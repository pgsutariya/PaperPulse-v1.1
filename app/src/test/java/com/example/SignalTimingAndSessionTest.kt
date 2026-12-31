package com.example

import com.example.domain.analysis.SessionCalendar
import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.score.EntryType
import com.example.domain.score.SessionTimes
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.signal.SignalStopManager
import com.example.domain.signal.SignalTimingConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Simulated-clock tests covering both signal timing fixes:
 * 1. Root-cause trigger <= armed fixes + configurable 30-60s minimum arm-to-trigger gap.
 * 2. Central NSE/BSE Dec 2026 session rules (cash 09:15-15:30, CAS 15:30-15:40 blocked,
 *    equity F&O 09:15-15:45, expiring index derivatives 09:15-15:30, weekends & holidays).
 */
class SignalTimingAndSessionTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun istMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, s, 0, ist).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        SignalTimingConfig.resetToDefault()
        SignalStopManager.clearMonotonicCache()
    }

    @After
    fun tearDown() {
        SignalTimingConfig.resetToDefault()
        SignalStopManager.clearMonotonicCache()
    }

    // --------------------------------------------------------- SignalTimingConfig clamping

    @Test
    fun `arm-to-trigger gap defaults to 30s and clamps strictly to 30-60s`() {
        assertEquals(30L, SignalTimingConfig.minArmToTriggerSeconds)
        assertEquals(30_000L, SignalTimingConfig.minArmToTriggerGapMillis)

        SignalTimingConfig.setMinArmToTriggerSeconds(5L)
        assertEquals(30L, SignalTimingConfig.minArmToTriggerSeconds)

        SignalTimingConfig.setMinArmToTriggerSeconds(45L)
        assertEquals(45L, SignalTimingConfig.minArmToTriggerSeconds)
        assertEquals(45_000L, SignalTimingConfig.minArmToTriggerGapMillis)

        SignalTimingConfig.setMinArmToTriggerSeconds(120L)
        assertEquals(60L, SignalTimingConfig.minArmToTriggerSeconds)
        assertEquals(60_000L, SignalTimingConfig.minArmToTriggerGapMillis)
    }

    // --------------------------------------------------------- SignalStopManager timing fixes

    @Test
    fun `SignalStopManager ignores touch at armed+10s and triggers only on fresh touch after 30s gap`() {
        val armed = istMillis(2026, 12, 7, 10, 0, 0)

        // Touch at armed + 10s must be ignored.
        val at10s = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 95.0,
            initialStop = 95.0,
            target1 = 110.0,
            isLong = true,
            livePrice = 101.0,
            nowMillis = armed + 10_000L,
            armedAtMillis = armed
        )
        assertFalse(at10s.isTriggered)
        assertNull(at10s.triggeredAtMillis)

        // Touch at armed + 29s must still be ignored.
        val at29s = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 95.0,
            initialStop = 95.0,
            target1 = 110.0,
            isLong = true,
            livePrice = 101.0,
            nowMillis = armed + 29_000L,
            armedAtMillis = armed
        )
        assertFalse(at29s.isTriggered)

        // Pullback at armed + 30s does NOT trigger from the earlier touch at +10s.
        val pullbackAt30s = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 95.0,
            initialStop = 95.0,
            target1 = 110.0,
            isLong = true,
            livePrice = 98.0,
            nowMillis = armed + 30_000L,
            armedAtMillis = armed
        )
        assertFalse(pullbackAt30s.isTriggered)

        // Fresh valid touch at armed + 35s triggers with triggeredAtMillis > armedAtMillis.
        val freshAt35s = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 95.0,
            initialStop = 95.0,
            target1 = 110.0,
            isLong = true,
            livePrice = 100.5,
            nowMillis = armed + 35_000L,
            armedAtMillis = armed
        )
        assertTrue(freshAt35s.isTriggered)
        assertEquals(armed + 35_000L, freshAt35s.triggeredAtMillis)
        assertTrue(freshAt35s.triggeredAtMillis!! > armed)
    }

    @Test
    fun `SignalStopManager blocks stale monotonic cache reuse on re-arm and rejects pre-arm trigger timestamp`() {
        val firstArm = istMillis(2026, 12, 7, 10, 0, 0)
        val key = "signal:rearm_test"

        // First arm triggers validly at +35s.
        val first = SignalStopManager.evaluateMonotonic(
            key = key,
            entry = 250.0,
            currentStop = 240.0,
            initialStop = 240.0,
            target1 = 270.0,
            isLong = true,
            livePrice = 252.0,
            nowMillis = firstArm + 35_000L,
            armedAtMillis = firstArm
        )
        assertTrue(first.isTriggered)
        assertEquals(firstArm + 35_000L, first.triggeredAtMillis)

        // Re-arm with identical entry/SL/direction at 10:05:00 must NOT inherit 10:00:35!
        val secondArm = istMillis(2026, 12, 7, 10, 5, 0)
        val secondAt10s = SignalStopManager.evaluateMonotonic(
            key = key,
            entry = 250.0,
            currentStop = 240.0,
            initialStop = 240.0,
            target1 = 270.0,
            isLong = true,
            livePrice = 252.0,
            nowMillis = secondArm + 10_000L,
            prevTriggeredAtMillis = firstArm + 35_000L, // stale pre-rearm timestamp
            armedAtMillis = secondArm
        )
        assertFalse(secondAt10s.isTriggered)
        assertNull(secondAt10s.triggeredAtMillis)

        // After gap with fresh touch, triggers cleanly at 10:05:32 (> secondArm).
        val secondAt32s = SignalStopManager.evaluateMonotonic(
            key = key,
            entry = 250.0,
            currentStop = 240.0,
            initialStop = 240.0,
            target1 = 270.0,
            isLong = true,
            livePrice = 251.0,
            nowMillis = secondArm + 32_000L,
            armedAtMillis = secondArm
        )
        assertTrue(secondAt32s.isTriggered)
        assertEquals(secondArm + 32_000L, secondAt32s.triggeredAtMillis)
    }

    @Test
    fun `SignalStopManager honors canTrigger=false outside session even after gap`() {
        val armed = istMillis(2026, 12, 7, 15, 25, 0)
        val afterClose = istMillis(2026, 12, 7, 15, 35, 0)
        val result = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 95.0,
            initialStop = 95.0,
            target1 = 110.0,
            isLong = true,
            livePrice = 102.0,
            nowMillis = afterClose,
            armedAtMillis = armed,
            canTrigger = false
        )
        assertFalse(result.isTriggered)
        assertNull(result.triggeredAtMillis)
    }

    // --------------------------------------------------------- SetupTracker simulated clock

    @Test
    fun `SetupTracker ignores STOP touch at armed+10s and pullback at +35s does not trigger`() {
        val armedAt = istMillis(2026, 12, 7, 10, 0, 0)
        val cashTimes = SessionTimes.forInstrument(MarketSegment.NSE, InstrumentType.STOCK)
        val prop = SetupTracker.Proposal(
            direction = 1,
            label = "BUY TEST",
            trigger = 100.0,
            stop = 95.0,
            target1 = 110.0,
            target2 = 115.0,
            target3 = 120.0,
            entryType = EntryType.STOP
        )

        // Arm at 10:00:00 with spot below trigger.
        val (i0, s0) = SetupTracker.interval(SetupTracker.SymbolState("TEST"), armedAt, ist, spot = 99.0)
        val armed = SetupTracker.update(s0, armedAt, ist, cashTimes, i0, mapOf(SetupTier.SCALP to prop))
        assertEquals(SetupStatus.WAITING, armed.state.tier(SetupTier.SCALP).open!!.status)

        // Touch at armed + 10s (spot = 101.0 >= trigger 100.0) MUST be ignored.
        val t10 = armedAt + 10_000L
        val (i10, s10) = SetupTracker.interval(armed.state, t10, ist, spot = 101.0)
        val u10 = SetupTracker.update(s10, t10, ist, cashTimes, i10, mapOf(SetupTier.SCALP to prop))
        assertEquals(SetupStatus.WAITING, u10.state.tier(SetupTier.SCALP).open!!.status)
        assertNull(u10.state.tier(SetupTier.SCALP).open!!.triggeredAtMillis)

        // Pullback at armed + 35s (spot = 99.2 < trigger 100.0): must NOT trigger off stale lastSpot=101!
        val t35 = armedAt + 35_000L
        val (i35, s35) = SetupTracker.interval(u10.state, t35, ist, spot = 99.2)
        val u35 = SetupTracker.update(s35, t35, ist, cashTimes, i35, mapOf(SetupTier.SCALP to prop))
        assertEquals(SetupStatus.WAITING, u35.state.tier(SetupTier.SCALP).open!!.status)
        assertNull(u35.state.tier(SetupTier.SCALP).open!!.triggeredAtMillis)

        // Fresh valid touch at armed + 45s (spot = 100.5 >= trigger 100.0) triggers!
        val t45 = armedAt + 45_000L
        val (i45, s45) = SetupTracker.interval(u35.state, t45, ist, spot = 100.5)
        val u45 = SetupTracker.update(s45, t45, ist, cashTimes, i45, mapOf(SetupTier.SCALP to prop))
        val triggered = u45.state.tier(SetupTier.SCALP).open!!
        assertEquals(SetupStatus.ACTIVE, triggered.status)
        assertEquals(t45, triggered.triggeredAtMillis)
        assertTrue(triggered.triggeredAtMillis!! > armedAt)
    }

    @Test
    fun `SetupTracker ignores LIMIT touch during gap and expires waiting setup at segment close`() {
        val armedAt = istMillis(2026, 12, 7, 14, 0, 0)
        val cashTimes = SessionTimes.forInstrument(MarketSegment.NSE, InstrumentType.STOCK)
        val limitProp = SetupTracker.Proposal(
            direction = 1,
            label = "BUY LIMIT TEST",
            trigger = 100.0,
            stop = 95.0,
            target1 = 110.0,
            target2 = 115.0,
            target3 = 120.0,
            entryType = EntryType.LIMIT,
            confirmPoints = 0.0
        )

        val (i0, s0) = SetupTracker.interval(SetupTracker.SymbolState("LIMITTEST"), armedAt, ist, spot = 102.0)
        val armed = SetupTracker.update(s0, armedAt, ist, cashTimes, i0, mapOf(SetupTier.SCALP to limitProp))
        assertEquals(SetupStatus.WAITING, armed.state.tier(SetupTier.SCALP).open!!.status)

        // Touch during gap (+10s) must not latch touchedAtMillis or trigger.
        val t10 = armedAt + 10_000L
        val (i10, s10) = SetupTracker.interval(armed.state, t10, ist, spot = 99.5)
        val u10 = SetupTracker.update(s10, t10, ist, cashTimes, i10, mapOf(SetupTier.SCALP to limitProp))
        val stillWaiting = u10.state.tier(SetupTier.SCALP).open!!
        assertEquals(SetupStatus.WAITING, stillWaiting.status)
        assertNull(stillWaiting.touchedAtMillis)

        // At cash close (15:30:00), waiting setup expires without triggering; canArm=false prevents re-arming.
        val atClose = istMillis(2026, 12, 7, 15, 30, 0)
        val (iClose, sClose) = SetupTracker.interval(u10.state, atClose, ist, spot = 99.5)
        val uClose = SetupTracker.update(
            state = sClose,
            nowMillis = atClose,
            zone = ist,
            times = cashTimes,
            interval = iClose,
            proposals = mapOf(SetupTier.SCALP to limitProp),
            canArm = false,
            canTrigger = false
        )
        assertTrue(uClose.closed.any { it.status == SetupStatus.EXPIRED })
        assertNull(uClose.state.tier(SetupTier.SCALP).open)
    }

    @Test
    fun `SetupTracker refuses to arm when canArm=false (closed session or holiday)`() {
        val holiday = istMillis(2026, 12, 25, 11, 0, 0)
        val times = SessionTimes.forInstrument(MarketSegment.NSE, InstrumentType.STOCK)
        val prop = SetupTracker.Proposal(1, "BUY", 100.0, 95.0, 110.0, 115.0, 120.0)
        val (i, s) = SetupTracker.interval(SetupTracker.SymbolState("HOLIDAYTEST"), holiday, ist, spot = 99.0)
        val u = SetupTracker.update(s, holiday, ist, times, i, mapOf(SetupTier.SCALP to prop), canArm = false, canTrigger = false)
        assertNull(u.state.tier(SetupTier.SCALP).open)
    }

    // --------------------------------------------------------- Dec 2026 NSE/BSE session rules

    @Test
    fun `NSE and BSE Dec 2026 session boundaries for cash, CAS, equity FO, expiring index, weekend, holiday`() {
        // Monday 2026-12-07 (trading day after Dec 7 2026 circular effective date)
        val beforeOpen = istMillis(2026, 12, 7, 9, 14, 59)
        val open = istMillis(2026, 12, 7, 9, 15, 0)
        val cashLastSec = istMillis(2026, 12, 7, 15, 29, 59)
        val cashCloseCasStart = istMillis(2026, 12, 7, 15, 30, 0)
        val duringCas = istMillis(2026, 12, 7, 15, 35, 0)
        val afterCasBeforeFoClose = istMillis(2026, 12, 7, 15, 44, 59)
        val foClose = istMillis(2026, 12, 7, 15, 45, 0)
        val postCloseSession = istMillis(2026, 12, 7, 15, 55, 0)

        for (seg in listOf(MarketSegment.NSE, MarketSegment.BSE)) {
            // Cash: 09:15 <= t < 15:30; CAS (15:30-15:40) and post-close (15:50-16:00) blocked
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, beforeOpen, InstrumentType.STOCK))
            assertTrue(MarketClock.isExchangeOpenForSignals(seg, open, InstrumentType.STOCK))
            assertTrue(MarketClock.isExchangeOpenForSignals(seg, cashLastSec, InstrumentType.STOCK))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, cashCloseCasStart, InstrumentType.STOCK))
            assertTrue(SessionCalendar.isClosingAuctionWindow(cashCloseCasStart, seg))
            assertTrue(SessionCalendar.isClosingAuctionWindow(duringCas, seg))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, duringCas, InstrumentType.STOCK))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, postCloseSession, InstrumentType.STOCK))

            // Equity F&O (non-expiring): 09:15 <= t < 15:45
            assertTrue(MarketClock.isExchangeOpenForSignals(seg, cashCloseCasStart, InstrumentType.FUTURES))
            assertTrue(MarketClock.isExchangeOpenForSignals(seg, duringCas, InstrumentType.OPTIONS))
            assertTrue(MarketClock.isExchangeOpenForSignals(seg, afterCasBeforeFoClose, InstrumentType.FUTURES))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, foClose, InstrumentType.FUTURES))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, foClose, InstrumentType.OPTIONS))

            // Expiring index derivatives stop at 15:30
            assertTrue(MarketClock.isExchangeOpenForSignals(seg, cashLastSec, InstrumentType.OPTIONS, isExpiringIndexDerivative = true))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, cashCloseCasStart, InstrumentType.OPTIONS, isExpiringIndexDerivative = true))
            assertFalse(MarketClock.isExchangeOpenForSignals(seg, duringCas, InstrumentType.FUTURES, isExpiringIndexDerivative = true))
        }

        // Weekend (Saturday 2026-12-12) blocked
        val sat = istMillis(2026, 12, 12, 11, 0, 0)
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, sat, InstrumentType.STOCK))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, sat, InstrumentType.FUTURES))

        // Exchange holiday (Christmas Friday 2026-12-25) blocked for cash and F&O
        val xmas = istMillis(2026, 12, 25, 11, 0, 0)
        assertFalse(SessionCalendar.isTradingDay(LocalDate.of(2026, 12, 25), MarketSegment.NSE))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, xmas, InstrumentType.STOCK))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, xmas, InstrumentType.OPTIONS))

        // SessionTimes helper matches central config
        assertEquals(LocalTime.of(15, 30), SessionTimes.forInstrument(MarketSegment.NSE, InstrumentType.STOCK).close)
        assertEquals(LocalTime.of(15, 45), SessionTimes.forInstrument(MarketSegment.NSE, InstrumentType.OPTIONS).close)
        assertEquals(LocalTime.of(15, 30), SessionTimes.forInstrument(MarketSegment.NSE, InstrumentType.OPTIONS, isExpiringIndexDerivative = true).close)

        // MCX and CRYPTO unchanged
        val mcxEvening = istMillis(2026, 12, 7, 20, 0, 0)
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.MCX, mcxEvening))
        assertTrue(MarketClock.isExchangeOpenForSignals(MarketSegment.CRYPTO, xmas))
    }

    @Test
    fun `closed NSE and BSE sessions yield empty open targets and block post-close bar timestamps`() {
        val afterBothCloses = istMillis(2026, 12, 7, 16, 5, 0)
        val indiaUniverse = listOf(
            MarketSegment.NSE to InstrumentType.STOCK,
            MarketSegment.NSE to InstrumentType.FUTURES,
            MarketSegment.BSE to InstrumentType.STOCK,
            MarketSegment.BSE to InstrumentType.OPTIONS
        )
        val openTargets = indiaUniverse.filter { (seg, type) ->
            MarketClock.isExchangeOpenForSignals(seg, afterBothCloses, type)
        }
        assertTrue("Closed NSE/BSE universe must not produce scan targets", openTargets.isEmpty())

        // Even during an open session, a bar stamped at/after close must be blocked.
        val cashCloseBar = istMillis(2026, 12, 7, 15, 30, 0)
        val foCloseBar = istMillis(2026, 12, 7, 15, 45, 0)
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, cashCloseBar, InstrumentType.STOCK))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, cashCloseBar, InstrumentType.STOCK))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.NSE, foCloseBar, InstrumentType.FUTURES))
        assertFalse(MarketClock.isExchangeOpenForSignals(MarketSegment.BSE, foCloseBar, InstrumentType.OPTIONS))
    }
}
