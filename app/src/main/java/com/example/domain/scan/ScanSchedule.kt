package com.example.domain.scan

import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment

/**
 * When a scheduled scan should run, and over which exchanges.
 *
 * Pure decision logic over [MarketClock], so it is unit-testable without a device. The Android
 * pieces ([com.example.data.scan.MarketScanService] and
 * [com.example.data.scan.MarketScanWorker]) only ask it questions.
 */
object ScanSchedule {

    /**
     * Minutes between scans while a market is open.
     *
     * Five is not a preference: the shortest tracked tier expires fifteen minutes after arming and
     * the open-interest build-up read compares against a scan 10–25 minutes old, so a slower clock
     * silently drops setups and starves that comparison.
     */
    const val CADENCE_MINUTES = 5L

    /** Segments a scheduled scan covers. Crypto is excluded: it is driven by its live socket. */
    val SCHEDULED_SEGMENTS: List<MarketSegment> = listOf(
        MarketSegment.NSE,
        MarketSegment.BSE,
        MarketSegment.MCX,
        MarketSegment.US_STOCK,
        MarketSegment.FOREX
    )

    /** Segments whose session is open at [nowMillis]. */
    fun openSegments(nowMillis: Long = System.currentTimeMillis()): List<MarketSegment> =
        SCHEDULED_SEGMENTS.filter {
            MarketClock.isMarketSessionOpen(it, InstrumentType.STOCK, nowMillis)
        }

    /** True when at least one scheduled segment is trading. */
    fun shouldScan(nowMillis: Long = System.currentTimeMillis()): Boolean =
        openSegments(nowMillis).isNotEmpty()

    /**
     * Short status line for the ongoing scan notification, e.g. `"Scanning NSE, BSE"`.
     * Returns null when nothing is open, which is the signal to stand the service down.
     */
    fun statusLabel(nowMillis: Long = System.currentTimeMillis()): String? {
        val open = openSegments(nowMillis)
        if (open.isEmpty()) return null
        return "Scanning " + open.joinToString(", ") { it.label }
    }

    /**
     * Milliseconds until the next scan tick, aligned to the wall clock so scans land on :00, :05,
     * :10 and so on. Alignment keeps the stored history evenly spaced, which is what the
     * build-up comparison assumes when it looks for a run "about fifteen minutes ago".
     */
    fun millisUntilNextTick(nowMillis: Long = System.currentTimeMillis()): Long {
        val period = CADENCE_MINUTES * 60_000L
        val past = nowMillis.mod(period)
        return if (past == 0L) period else period - past
    }
}
