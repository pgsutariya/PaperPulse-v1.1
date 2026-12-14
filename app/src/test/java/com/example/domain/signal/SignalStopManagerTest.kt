package com.example.domain.signal

import com.example.data.local.PaperPulseDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneId

class SignalStopManagerTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    @Test
    fun `long signal stays waiting below entry and triggers once entry reached`() {
        val t0 = 1_700_000_000_000L
        val waiting = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 90.0,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 98.0,
            nowMillis = t0
        )
        assertFalse(waiting.isTriggered)
        assertNull(waiting.triggeredAtMillis)
        assertEquals(90.0, waiting.effectiveStop, 1e-6)
        assertEquals("Waiting", waiting.statusBadge())
        assertEquals("Stop", waiting.stopLabel())

        val triggered = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = waiting.effectiveStop,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 102.0,
            nowMillis = t0 + 10_000L
        )
        assertTrue(triggered.isTriggered)
        assertEquals(t0 + 10_000L, triggered.triggeredAtMillis)
        assertFalse(triggered.isStopAtCost)
        assertEquals(90.0, triggered.effectiveStop, 1e-6)
        assertEquals("In trade", triggered.statusBadge())
    }

    @Test
    fun `long signal moves stop loss cost to cost at 50 percent progress toward target 1`() {
        val t0 = 1_700_000_000_000L
        // Entry 100, SL 90 (1R = 10), T1 120 -> 50% progress to T1 is 110.
        val halfWay = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 90.0,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 110.0,
            nowMillis = t0 + 20_000L,
            prevTriggeredAtMillis = t0
        )
        assertTrue(halfWay.isStopAtCost)
        assertFalse(halfWay.isTrailing)
        assertEquals(100.0, halfWay.effectiveStop, 1e-6)
        assertEquals(t0 + 20_000L, halfWay.breakEvenAtMillis)
        assertEquals("SL (Cost)", halfWay.stopLabel())
        assertEquals("SL at Cost", halfWay.statusBadge())

        // Pullback after moving to cost must never loosen SL back to 90.
        val pullback = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = halfWay.effectiveStop,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 103.0,
            nowMillis = t0 + 30_000L,
            prevTriggeredAtMillis = halfWay.triggeredAtMillis,
            prevBreakEvenAtMillis = halfWay.breakEvenAtMillis,
            prevBestPrice = halfWay.bestPrice
        )
        assertEquals(100.0, pullback.effectiveStop, 1e-6)
        assertTrue(pullback.isStopAtCost)
    }

    @Test
    fun `long signal trails 0_5R behind best price after target 1 and never loosens`() {
        val t0 = 1_700_000_000_000L
        // Entry 100, Initial SL 90 (1R = 10, 0.5R = 5), T1 120.
        val atT1 = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = 100.0,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 120.0,
            nowMillis = t0 + 40_000L,
            prevTriggeredAtMillis = t0,
            prevBreakEvenAtMillis = t0 + 20_000L,
            prevBestPrice = 115.0
        )
        assertTrue(atT1.isTrailing)
        assertEquals(115.0, atT1.effectiveStop, 1e-6) // 120 - 0.5 * 10 = 115
        assertEquals("Trail SL (-0.5R)", atT1.stopLabel())
        assertEquals("T1 · Trail 0.5R", atT1.statusBadge())

        // Price extends to 132 -> trail advances to 127.
        val extended = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = atT1.effectiveStop,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 132.0,
            nowMillis = t0 + 50_000L,
            prevTriggeredAtMillis = atT1.triggeredAtMillis,
            prevBreakEvenAtMillis = atT1.breakEvenAtMillis,
            prevT1ReachedAtMillis = atT1.t1ReachedAtMillis,
            prevBestPrice = atT1.bestPrice
        )
        assertEquals(127.0, extended.effectiveStop, 1e-6)

        // Price pulls back to 129 -> trail holds at 127.
        val pullback = SignalStopManager.evaluateTick(
            entry = 100.0,
            currentStop = extended.effectiveStop,
            initialStop = 90.0,
            target1 = 120.0,
            isLong = true,
            livePrice = 129.0,
            nowMillis = t0 + 60_000L,
            prevTriggeredAtMillis = extended.triggeredAtMillis,
            prevBreakEvenAtMillis = extended.breakEvenAtMillis,
            prevT1ReachedAtMillis = extended.t1ReachedAtMillis,
            prevBestPrice = extended.bestPrice
        )
        assertEquals(127.0, pullback.effectiveStop, 1e-6)
    }

    @Test
    fun `short signal moves cost to cost at 50 percent and trails 0_5R after T1`() {
        val t0 = 1_700_000_000_000L
        // Entry 200, SL 210 (1R = 10, 0.5R = 5), T1 180 -> 50% progress is 190.
        val atHalf = SignalStopManager.evaluateTick(
            entry = 200.0,
            currentStop = 210.0,
            initialStop = 210.0,
            target1 = 180.0,
            isLong = false,
            livePrice = 190.0,
            nowMillis = t0 + 15_000L
        )
        assertTrue(atHalf.isTriggered)
        assertTrue(atHalf.isStopAtCost)
        assertEquals(200.0, atHalf.effectiveStop, 1e-6)

        // Price drops to 170 (past T1=180) -> trailed SL = 170 + 0.5 * 10 = 175.
        val pastT1 = SignalStopManager.evaluateTick(
            entry = 200.0,
            currentStop = atHalf.effectiveStop,
            initialStop = 210.0,
            target1 = 180.0,
            isLong = false,
            livePrice = 170.0,
            nowMillis = t0 + 30_000L,
            prevTriggeredAtMillis = atHalf.triggeredAtMillis,
            prevBreakEvenAtMillis = atHalf.breakEvenAtMillis,
            prevBestPrice = atHalf.bestPrice
        )
        assertTrue(pastT1.isTrailing)
        assertEquals(175.0, pastT1.effectiveStop, 1e-6)
        assertEquals("Trail SL (-0.5R)", pastT1.stopLabel())
    }

    @Test
    fun `formatTimingLine matches Data Dash Armed Triggered SL to cost IST format`() {
        val baseDay = ZonedDateTime.of(2026, 6, 10, 9, 15, 0, 0, ist)
        val armed = baseDay.toInstant().toEpochMilli()
        val triggered = baseDay.plusMinutes(5).plusSeconds(12).toInstant().toEpochMilli()
        val breakEven = baseDay.plusMinutes(18).plusSeconds(45).toInstant().toEpochMilli()
        val now = baseDay.plusMinutes(25).toInstant().toEpochMilli()

        val waitingLine = SignalStopManager.formatTimingLine(
            armedAtMillis = armed,
            triggeredAtMillis = null,
            breakEvenAtMillis = null,
            nowMillis = now
        )
        assertEquals("Armed 09:15:00 IST", waitingLine)

        val fullLine = SignalStopManager.formatTimingLine(
            armedAtMillis = armed,
            triggeredAtMillis = triggered,
            breakEvenAtMillis = breakEven,
            nowMillis = now
        )
        assertEquals(
            "Armed 09:15:00 IST · Triggered 09:20:12 IST · SL to cost 09:33:45 IST",
            fullLine
        )
    }

    @Test
    fun `evaluateMonotonic never loosens stop loss when LTP moves up and down for LONG`() {
        SignalStopManager.clearMonotonicCache()
        val key = "pattern:long_oscillation"
        val t0 = 1_700_000_000_000L

        // Entry 100, Initial SL 90 (1R = 10, 0.5R = 5), T1 120.
        // 1. Trigger and reach 50% (110) -> SL locks to cost (100).
        val s1 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 110.0, nowMillis = t0
        )
        assertEquals(100.0, s1.effectiveStop, 1e-6)
        assertTrue(s1.isStopAtCost)

        // 2. LTP dips back to 102 -> SL MUST stay at 100 (never drop back to 90), even with static inputs.
        val s2 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 102.0, nowMillis = t0 + 5_000L
        )
        assertEquals(100.0, s2.effectiveStop, 1e-6)
        assertTrue(s2.isStopAtCost)

        // 3. LTP spikes past T1 to 132 -> SL trails to 132 - 5 = 127.
        val s3 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 132.0, nowMillis = t0 + 10_000L
        )
        assertEquals(127.0, s3.effectiveStop, 1e-6)
        assertTrue(s3.isTrailing)

        // 4. LTP drops to 124 and then 118 -> SL MUST stay locked at 127 (never loosen).
        val s4 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 124.0, nowMillis = t0 + 15_000L
        )
        assertEquals(127.0, s4.effectiveStop, 1e-6)

        val s5 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 118.0, nowMillis = t0 + 20_000L
        )
        assertEquals(127.0, s5.effectiveStop, 1e-6)

        // 5. LTP pushes to new high 140 -> SL advances to 135, then holds on dip to 136.
        val s6 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 140.0, nowMillis = t0 + 25_000L
        )
        assertEquals(135.0, s6.effectiveStop, 1e-6)

        val s7 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 100.0, currentStop = 90.0, initialStop = 90.0,
            target1 = 120.0, isLong = true, livePrice = 136.0, nowMillis = t0 + 30_000L
        )
        assertEquals(135.0, s7.effectiveStop, 1e-6)
        SignalStopManager.clearMonotonicCache()
    }

    @Test
    fun `evaluateMonotonic never loosens stop loss when LTP bounces for SHORT`() {
        SignalStopManager.clearMonotonicCache()
        val key = "pattern:short_oscillation"
        val t0 = 1_700_000_000_000L

        // Entry 200, Initial SL 210 (1R = 10, 0.5R = 5), T1 180.
        val s1 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 200.0, currentStop = 210.0, initialStop = 210.0,
            target1 = 180.0, isLong = false, livePrice = 168.0, nowMillis = t0
        )
        assertEquals(173.0, s1.effectiveStop, 1e-6) // 168 + 5 = 173

        // LTP bounces up to 185 -> SL MUST stay locked at 173 (never rise back up).
        val s2 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 200.0, currentStop = 210.0, initialStop = 210.0,
            target1 = 180.0, isLong = false, livePrice = 185.0, nowMillis = t0 + 5_000L
        )
        assertEquals(173.0, s2.effectiveStop, 1e-6)

        // LTP drops to new low 160 -> SL tightens to 165, then stays at 165 on bounce.
        val s3 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 200.0, currentStop = 210.0, initialStop = 210.0,
            target1 = 180.0, isLong = false, livePrice = 160.0, nowMillis = t0 + 10_000L
        )
        assertEquals(165.0, s3.effectiveStop, 1e-6)

        val s4 = SignalStopManager.evaluateMonotonic(
            key = key, entry = 200.0, currentStop = 210.0, initialStop = 210.0,
            target1 = 180.0, isLong = false, livePrice = 172.0, nowMillis = t0 + 15_000L
        )
        assertEquals(165.0, s4.effectiveStop, 1e-6)
        SignalStopManager.clearMonotonicCache()
    }

    @Test
    fun `database migration 15 to 16 is registered with exact versions`() {
        val migration = PaperPulseDatabase.MIGRATION_15_16
        assertNotNull(migration)
        assertEquals(15, migration.startVersion)
        assertEquals(16, migration.endVersion)
    }
}
