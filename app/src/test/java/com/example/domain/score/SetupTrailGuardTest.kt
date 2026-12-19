package com.example.domain.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupTrailGuardTest {

    private fun sampleSetup(id: String, stop: Double = 99.0): TrackedSetup = TrackedSetup(
        id = id,
        symbol = "NIFTY",
        tier = SetupTier.SCALP,
        direction = 1,
        label = "TEST BUY",
        trigger = 100.0,
        stop = stop,
        initialStop = 98.0,
        target1 = 104.0,
        target2 = 106.0,
        target3 = 108.0,
        status = SetupStatus.AT_T1,
        armedAtMillis = 1_000L
    )

    @Test
    fun `blocks overlapping or sub-threshold trail writes and prunes closed ids`() {
        val guard = SetupTrailGuard(minIntervalMs = 1_500L)
        val setup = sampleSetup("s1", stop = 100.0)

        // Tiny sub-tick jitter (< 0.5% of 1R = 0.01) is ignored
        assertFalse(guard.tryAcquireTrail(setup, candidateStop = 100.002, nowMillis = 2_000L))

        // Meaningful stop improvement succeeds once
        assertTrue(guard.tryAcquireTrail(setup, candidateStop = 101.0, nowMillis = 2_000L))

        // While in-flight, even a higher candidate is rejected
        assertFalse(guard.tryAcquireTrail(setup, candidateStop = 101.5, nowMillis = 2_100L))

        // Finish cleanly; within cooldown window it still throttles
        guard.finishTrail("s1", succeeded = true)
        assertFalse(guard.tryAcquireTrail(setup.copy(stop = 101.0), candidateStop = 101.5, nowMillis = 2_500L))

        // After cooldown + meaningful advance, next trail succeeds
        assertTrue(guard.tryAcquireTrail(setup.copy(stop = 101.0), candidateStop = 101.5, nowMillis = 3_600L))
        guard.finishTrail("s1", succeeded = true)

        // Pruning drops closed IDs
        guard.retainOpenIds(emptySet())
        assertEquals(0, guard.trackedCount())
    }
}
