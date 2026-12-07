package com.example.domain.scan

import com.example.domain.analysis.SessionCalendar
import com.example.domain.analysis.SessionPhase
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

    /** Segments whose **regular** session is open at [nowMillis]. */
    fun openSegments(nowMillis: Long = System.currentTimeMillis()): List<MarketSegment> =
        SCHEDULED_SEGMENTS.filter {
            MarketClock.isMarketSessionOpen(it, InstrumentType.STOCK, nowMillis)
        }

    /**
     * True when at least one scheduled segment is trading.
     *
     * Regular sessions only, deliberately — extended hours do **not** start the scanner. A scan
     * does not just look: it feeds [com.example.data.scan.SetupTrackerRepository], which arms
     * tracked setups from what it sees. Arming off a US pre-market print or an NSE closing auction
     * would size a trade against a book an order of magnitude thinner than the one it will be
     * exited into, and the exit is pinned to the regular close either way (see
     * [com.example.domain.score.SessionTimes]). Extended hours are reported — [phases],
     * [extendedOnlySegments], [statusLabel] — and not acted on.
     */
    fun shouldScan(nowMillis: Long = System.currentTimeMillis()): Boolean =
        openSegments(nowMillis).isNotEmpty()

    /** Phase of each scheduled segment at [nowMillis], for display and diagnostics. */
    fun phases(nowMillis: Long = System.currentTimeMillis()): Map<MarketSegment, SessionPhase> =
        SCHEDULED_SEGMENTS.associateWith { SessionCalendar.phaseAt(nowMillis, it) }

    /**
     * Segments accepting orders only in an extended phase — pre-open or post-close — and so visible
     * to a user but not scanned.
     *
     * Note that this is read from [SessionCalendar] while [openSegments] is read from
     * [MarketClock]. The two disagree by fifteen minutes for Indian equities, because MarketClock's
     * notion of "open" ends at the 15:15 intraday square-off rather than at the 15:30 close. That
     * predates this function and is not quietly reconciled here: unifying them moves when the
     * scanner stops, which is a change with its own blast radius.
     */
    fun extendedOnlySegments(nowMillis: Long = System.currentTimeMillis()): List<MarketSegment> {
        val regular = openSegments(nowMillis).toSet()
        return SCHEDULED_SEGMENTS.filter {
            it !in regular && SessionCalendar.phaseAt(nowMillis, it).isThin
        }
    }

    /**
     * Short status line for the ongoing scan notification, e.g. `"Scanning NSE, BSE"`.
     * Returns null when nothing is open, which is the signal to stand the service down.
     *
     * Segments that are only in an extended phase are appended rather than listed as scanned, so
     * the notification never implies the scanner is working a market it is standing off from.
     */
    fun statusLabel(nowMillis: Long = System.currentTimeMillis()): String? {
        val open = openSegments(nowMillis)
        if (open.isEmpty()) return null
        val base = "Scanning " + open.joinToString(", ") { it.label }
        val extended = extendedOnlySegments(nowMillis)
        if (extended.isEmpty()) return base
        return base + " · " + extended.joinToString(", ") {
            "${it.label} ${SessionCalendar.phaseAt(nowMillis, it).label.lowercase()}"
        }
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
