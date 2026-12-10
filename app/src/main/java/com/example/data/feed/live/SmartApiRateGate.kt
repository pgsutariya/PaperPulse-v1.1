package com.example.data.feed.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps one SmartAPI endpoint inside Angel One's published throttle
 * (https://smartapi.angelbroking.com/docs/RateLimit). Requests over the limit are refused with
 * HTTP 403, so a caller that bursts loses data silently rather than just slowing down.
 *
 * Callers [acquire] a slot before each request and are delayed until one is free. The windows
 * slide, which is stricter than Angel's fixed per-second and per-minute buckets, and each carries
 * a small margin for clock skew between the phone and Angel's servers.
 *
 * [acquire] with a `reserve` leaves that many per-minute slots unused, so background work (the
 * history backfill at startup) cannot spend the whole minute's budget and keep a chart the user
 * just opened waiting. The lock is held only to read and record timestamps, never while waiting.
 */
class SmartApiRateGate(
    private val perSecond: Int,
    private val perMinute: Int? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    init {
        require(perSecond > 0) { "perSecond must be positive" }
        require(perMinute == null || perMinute > 0) { "perMinute must be positive" }
    }

    private val mutex = Mutex()
    private val stamps = ArrayDeque<Long>()

    suspend fun acquire(reserve: Int = 0) {
        while (true) {
            val wait = mutex.withLock {
                val now = clock()
                prune(now)
                val wait = waitMillis(now, reserve)
                if (wait <= 0L) stamps.addLast(now)
                wait
            }
            if (wait <= 0L) return
            sleep(wait)
        }
    }

    private fun prune(now: Long) {
        val keep = if (perMinute != null) MINUTE_WINDOW_MS else SECOND_WINDOW_MS
        while (stamps.isNotEmpty() && now - stamps.first() >= keep) stamps.removeFirst()
    }

    /** How long until a request may go, or 0 if it may go now. [stamps] is pruned and ascending. */
    private fun waitMillis(now: Long, reserve: Int): Long {
        var wait = 0L
        val inSecond = stamps.filter { now - it < SECOND_WINDOW_MS }
        if (inSecond.size >= perSecond) {
            wait = maxOf(wait, inSecond[inSecond.size - perSecond] + SECOND_WINDOW_MS - now)
        }
        if (perMinute != null) {
            val limit = (perMinute - reserve).coerceAtLeast(1)
            if (stamps.size >= limit) {
                wait = maxOf(wait, stamps[stamps.size - limit] + MINUTE_WINDOW_MS - now)
            }
        }
        return wait
    }

    companion object {
        const val SECOND_WINDOW_MS = 1_100L
        const val MINUTE_WINDOW_MS = 60_500L
    }
}
