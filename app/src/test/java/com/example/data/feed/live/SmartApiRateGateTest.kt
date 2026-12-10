package com.example.data.feed.live

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate against Angel One's documented limits, on a fake clock: [sleep] advances the clock
 * instead of waiting, so every timestamp below is exactly when the request would have gone out.
 */
class SmartApiRateGateTest {

    private var now = 1_000_000L
    private val sent = mutableListOf<Long>()

    private fun gate(perSecond: Int, perMinute: Int? = null) =
        SmartApiRateGate(perSecond, perMinute, clock = { now }, sleep = { now += it })

    private fun SmartApiRateGate.send(times: Int, reserve: Int = 0) = runBlocking {
        repeat(times) { acquire(reserve); sent += now }
    }

    private fun maxInWindow(window: Long): Int =
        sent.indices.maxOf { i -> sent.count { it >= sent[i] && it - sent[i] < window } }

    @Test
    fun `search goes out at most once a second`() {
        gate(perSecond = 1).send(5)
        assertEquals(1, maxInWindow(1_000L))
        assertTrue("five searches take about four seconds", sent.last() - sent.first() in 4_000L..4_600L)
    }

    @Test
    fun `candle requests stay under 2 a second and 40 a minute`() {
        // The startup backfill: 8 timeframes for each of 12 symbols.
        gate(perSecond = 2, perMinute = 40).send(96)
        assertTrue(maxInWindow(1_000L) <= 2)
        assertTrue(maxInWindow(60_000L) <= 40)
        assertEquals("nothing is refused or dropped, only paced", 96, sent.size)
    }

    @Test
    fun `the first requests in a quiet minute are not delayed`() {
        gate(perSecond = 2, perMinute = 40).send(2)
        assertEquals(sent.first(), sent.last())
    }

    @Test
    fun `background work leaves slots for the chart the user opens`() {
        val g = gate(perSecond = 2, perMinute = 40)
        g.send(30, reserve = 10) // the backfill uses its share of the minute
        val backfillDone = now
        g.send(1) // then the user opens a chart
        assertTrue("the chart's request waits no more than the per-second spacing", now - backfillDone <= SmartApiRateGate.SECOND_WINDOW_MS)
        sent.clear()
        g.send(1, reserve = 10) // but more backfill must wait for the minute to roll over
        assertTrue(now - backfillDone > 30_000L)
    }
}
