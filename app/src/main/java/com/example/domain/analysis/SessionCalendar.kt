package com.example.domain.analysis

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/**
 * A named part of an exchange's trading day.
 *
 * Kept separate from "open / closed" because the two things a caller can mean by open diverge once
 * extended hours exist: a pre-open auction has prices but no continuous book, and an after-hours
 * book has a continuous book but a fraction of the depth.
 */
enum class SessionPhase(val label: String) {
    /** Auction / order-collection window before the continuous session starts. */
    PRE_OPEN("Pre-open"),

    /** The continuous session. The only phase a position is managed against. */
    REGULAR("Regular"),

    /** Closing session, or extended / after-hours trading. Open, but thin. */
    POST_CLOSE("Post-close"),

    /** The venue is not accepting orders at all. */
    CLOSED("Closed");

    /** True for every phase in which the venue accepts orders. */
    val acceptsOrders: Boolean get() = this != CLOSED

    /** True when depth cannot be trusted the way the regular session's can. */
    val isThin: Boolean get() = this == PRE_OPEN || this == POST_CLOSE
}

/**
 * Exchange-aware session calendar used for candle bucketing, session VWAP resets,
 * pivots (previous session HLC) and ICT kill zones.
 *
 *  - NSE / BSE cash & F&O: 09:15–15:30 IST, Mon–Fri. Intraday bars anchored at 09:15 IST.
 *  - MCX: 09:00–23:30 IST, Mon–Fri. Intraday bars anchored at 09:00 IST.
 *  - CRYPTO: 24x7, UTC day (matches Binance candles).
 *  - US_STOCK / FOREX: 09:30–16:00 America/New_York, Mon–Fri, New York day.
 *
 * [sessionOpen] and [sessionClose] are the **regular** session only, and deliberately stay that
 * way: [com.example.domain.score.SessionTimes] derives every square-off and arm cutoff from
 * [sessionClose], so widening it would silently move when tracked trades are exited. The real
 * exchange day has more phases than that — see [SessionPhase], [sessionWindows] and [phaseAt] for
 * pre-open auctions and post-close / extended-hours windows, which are reported separately.
 */
object SessionCalendar {
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
    private const val MINUTE = 60_000L
    private const val DAY_MILLIS = 86_400_000L
    /** 15:30 IST, the end of NSE/BSE normal trading, as milliseconds after UTC midnight. */
    private const val NSE_CLOSE_UTC_MILLIS = 10 * 60 * 60_000L

    /**
     * Calendar zone that defines a "day"/"week"/"month" bar and a session key for this segment.
     *
     * US_STOCK and FOREX must NOT use IST: the US cash session is 19:00–01:30 IST, so an IST day
     * boundary falls in the middle of it, so one US session was being split across two D1 bars
     * (and two session-VWAP / ORB keys). New York time keeps a session inside a single bar and
     * handles US DST automatically.
     */
    fun zoneFor(segment: MarketSegment?): ZoneId = when (segment) {
        null, MarketSegment.CRYPTO -> ZoneOffset.UTC
        MarketSegment.US_STOCK, MarketSegment.FOREX -> NEW_YORK
        else -> IST
    }

    /**
     * Single source of truth for NSE/BSE exchange holidays (2026–2027).
     * Shared with [com.example.domain.options.IndexContractRegistry].
     */
    val NSE_BSE_HOLIDAYS_2026_2027: Set<LocalDate> = setOf(
        LocalDate.of(2026, 1, 26),
        LocalDate.of(2026, 3, 3),
        LocalDate.of(2026, 3, 26),
        LocalDate.of(2026, 3, 31),
        LocalDate.of(2026, 4, 3),
        LocalDate.of(2026, 4, 14),
        LocalDate.of(2026, 5, 1),
        LocalDate.of(2026, 5, 28),
        LocalDate.of(2026, 6, 26),
        LocalDate.of(2026, 9, 14),
        LocalDate.of(2026, 10, 2),
        LocalDate.of(2026, 10, 20),
        LocalDate.of(2026, 11, 10),
        LocalDate.of(2026, 11, 24),
        LocalDate.of(2026, 12, 25),
        LocalDate.of(2027, 1, 26)
    )

    /**
     * Single central config for NSE/BSE continuous signal-session hours effective 7 Dec 2026
     * (per SEBI / NSE / BSE circulars). MCX and all other markets remain unchanged.
     */
    val INDIA_SIGNAL_OPEN: LocalTime = LocalTime.of(9, 15)
    val INDIA_CASH_SIGNAL_CLOSE: LocalTime = LocalTime.of(15, 30)
    val INDIA_EQUITY_FO_SIGNAL_CLOSE: LocalTime = LocalTime.of(15, 45)
    val INDIA_EXPIRING_INDEX_DERIV_CLOSE: LocalTime = LocalTime.of(15, 30)
    val INDIA_CAS_START: LocalTime = LocalTime.of(15, 30)
    val INDIA_CAS_END: LocalTime = LocalTime.of(15, 40)
    val INDIA_POST_CLOSE_SESSION_START: LocalTime = LocalTime.of(15, 50)
    val INDIA_POST_CLOSE_SESSION_END: LocalTime = LocalTime.of(16, 0)

    /** Session open, expressed in [zoneFor] of the same segment. */
    fun sessionOpen(segment: MarketSegment?): LocalTime = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> INDIA_SIGNAL_OPEN
        MarketSegment.MCX -> LocalTime.of(9, 0)
        MarketSegment.US_STOCK -> LocalTime.of(9, 30)
        else -> LocalTime.MIDNIGHT
    }

    /** Session close, expressed in [zoneFor] of the same segment. */
    fun sessionClose(segment: MarketSegment?): LocalTime = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> INDIA_CASH_SIGNAL_CLOSE
        MarketSegment.MCX -> LocalTime.of(23, 30)
        MarketSegment.US_STOCK -> LocalTime.of(16, 0)
        else -> LocalTime.of(23, 59, 59)
    }

    /**
     * True if [date] is a weekday trading day (and not in [NSE_BSE_HOLIDAYS_2026_2027] for NSE/BSE).
     */
    fun isTradingDay(
        date: LocalDate,
        segment: MarketSegment?,
        holidays: Set<LocalDate> = NSE_BSE_HOLIDAYS_2026_2027
    ): Boolean {
        if (segment == null || segment == MarketSegment.CRYPTO) return true
        val dow = date.dayOfWeek
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false
        return if (segment == MarketSegment.NSE || segment == MarketSegment.BSE) {
            date !in holidays
        } else {
            true
        }
    }

    /**
     * Exclusive signal-session close time for [segment] / [instrumentType].
     *
     * Effective 7 Dec 2026 on NSE/BSE:
     * - Cash / index spot (`STOCK`): 15:30 IST (excludes CAS 15:30–15:40 and post-close 15:50–16:00).
     * - Equity F&O (`FUTURES` / `OPTIONS`, non-expiring index derivative): 15:45 IST.
     * - Expiring index derivatives (`isExpiringIndexDerivative = true`): 15:30 IST.
     *
     * MCX, US_STOCK, FOREX, and CRYPTO are unchanged.
     */
    fun signalSessionClose(
        segment: MarketSegment?,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isExpiringIndexDerivative: Boolean = false
    ): LocalTime = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> when {
            isExpiringIndexDerivative -> INDIA_EXPIRING_INDEX_DERIV_CLOSE
            instrumentType == InstrumentType.FUTURES || instrumentType == InstrumentType.OPTIONS ->
                INDIA_EQUITY_FO_SIGNAL_CLOSE
            else -> INDIA_CASH_SIGNAL_CLOSE
        }
        else -> sessionClose(segment)
    }

    /** True during NSE/BSE Closing Auction Session (15:30–15:40 IST) on trading days. */
    fun isClosingAuctionWindow(
        timestampMillis: Long,
        segment: MarketSegment?
    ): Boolean {
        if (segment != MarketSegment.NSE && segment != MarketSegment.BSE) return false
        val ist = Instant.ofEpochMilli(timestampMillis).atZone(IST)
        if (!isTradingDay(ist.toLocalDate(), segment)) return false
        val t = ist.toLocalTime()
        return !t.isBefore(INDIA_CAS_START) && t.isBefore(INDIA_CAS_END)
    }

    /**
     * Single gate for whether a signal may be armed or triggered at market-data timestamp
     * [timestampMillis].
     *
     * - NSE / BSE: weekdays, non-holidays only.
     *   - Cash (`STOCK` / spot): 09:15 <= t < 15:30 IST (CAS 15:30–15:40 & post-close 15:50–16:00 blocked).
     *   - Equity F&O (`FUTURES` / `OPTIONS`, not expiring index deriv): 09:15 <= t < 15:45 IST.
     *   - Expiring index derivative: 09:15 <= t < 15:30 IST.
     * - MCX: unchanged (weekdays 09:00–23:30 IST inclusive).
     * - US_STOCK: unchanged (weekdays 09:30–16:00 ET inclusive).
     * - FOREX: unchanged (Sun 17:00 ET – Fri 17:00 ET).
     * - CRYPTO: unchanged (24/7).
     */
    fun isOpenForSignals(
        segment: MarketSegment?,
        timestampMillis: Long,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isExpiringIndexDerivative: Boolean = false
    ): Boolean {
        if (segment == null || segment == MarketSegment.CRYPTO) return true
        return when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> {
                val ist = Instant.ofEpochMilli(timestampMillis).atZone(IST)
                if (!isTradingDay(ist.toLocalDate(), segment)) return false
                val t = ist.toLocalTime()
                val close = signalSessionClose(segment, instrumentType, isExpiringIndexDerivative)
                !t.isBefore(INDIA_SIGNAL_OPEN) && t.isBefore(close)
            }
            MarketSegment.MCX -> {
                val ist = Instant.ofEpochMilli(timestampMillis).atZone(IST)
                val t = ist.toLocalTime()
                isTradingDay(ist.toLocalDate(), segment) &&
                    !t.isBefore(sessionOpen(segment)) &&
                    !t.isAfter(sessionClose(segment))
            }
            MarketSegment.US_STOCK -> {
                val ny = Instant.ofEpochMilli(timestampMillis).atZone(NEW_YORK)
                val t = ny.toLocalTime()
                isTradingDay(ny.toLocalDate(), segment) &&
                    !t.isBefore(sessionOpen(segment)) &&
                    !t.isAfter(sessionClose(segment))
            }
            MarketSegment.FOREX -> {
                val ny = Instant.ofEpochMilli(timestampMillis).atZone(NEW_YORK)
                val t = ny.toLocalTime()
                val fxBoundary = LocalTime.of(17, 0)
                when (ny.dayOfWeek) {
                    DayOfWeek.SATURDAY -> false
                    DayOfWeek.SUNDAY -> !t.isBefore(fxBoundary)
                    DayOfWeek.FRIDAY -> t.isBefore(fxBoundary)
                    else -> true
                }
            }
            MarketSegment.CRYPTO -> true
        }
    }

    /**
     * Length of the **regular** session in minutes.
     *
     * Volatility accrues while a market is trading, not while it is shut, so anything scaling a
     * to-expiry figure down to an intraday horizon needs this rather than 1440 — see
     * [com.example.domain.score.ChainSniper.moveOver]. Continuous books (crypto, FX) come out at a
     * whole day, which is the right answer for them.
     */
    fun regularSessionMinutes(segment: MarketSegment?): Long =
        Duration.between(sessionOpen(segment), sessionClose(segment)).toMinutes()

    // ---------------------------------------------------------------------------------------
    // Session phases
    //
    // A trading day is not one window. NSE/BSE run a pre-open auction before 09:15 and a closing
    // session after 15:30; US equities trade pre-market from 04:00 and after-hours until 20:00 ET;
    // MCX's evening close moves with US daylight saving. Callers that ask "is the market open?"
    // mean one of two different questions once those exist — "may I trade now" and "should I be
    // looking now" — so the phase is reported instead of being folded into a single boolean.
    // ---------------------------------------------------------------------------------------

    /** Pre-open order-entry window of the Indian cash market. */
    private val INDIA_PRE_OPEN_START: LocalTime = LocalTime.of(9, 0)

    /**
     * NSE's closing session. The 15:30–15:40 gap is the price-determination window: the normal
     * market has closed and the closing session has not opened, so it is [SessionPhase.CLOSED]
     * rather than post-close.
     */
    private val INDIA_POST_CLOSE_START: LocalTime = LocalTime.of(15, 40)
    private val INDIA_POST_CLOSE_END: LocalTime = LocalTime.of(16, 0)

    /** US equities extended hours, in exchange local time. */
    private val US_PRE_MARKET_START: LocalTime = LocalTime.of(4, 0)
    private val US_AFTER_HOURS_END: LocalTime = LocalTime.of(20, 0)

    /**
     * MCX's non-agri evening close, which tracks the US clock: 23:30 IST while the US is on
     * daylight saving and 23:55 IST while it is on standard time. A fixed New-York reference moves
     * one hour later in IST outside US DST, which is the direction of this shift.
     *
     * Published secondary sources disagree on which value goes with which period, and none of the
     * ones reachable from here cites the MCX circular itself, so [sessionClose] keeps returning the
     * earlier 23:30 year-round. That is the conservative half of the uncertainty: everything derived
     * from [sessionClose] exits at or before the real close in both periods, whereas trusting the
     * later value in the wrong half of the year would schedule a square-off after the book shut.
     */
    private val MCX_CLOSE_US_DST: LocalTime = LocalTime.of(23, 30)
    private val MCX_CLOSE_US_STANDARD: LocalTime = LocalTime.of(23, 55)

    /** True when the US is observing daylight saving at this instant. */
    private fun isUsDaylightSaving(timestampMillis: Long): Boolean =
        NEW_YORK.rules.isDaylightSavings(Instant.ofEpochMilli(timestampMillis))

    /**
     * The phases of one trading day for a segment, all expressed in [zoneFor] of that segment.
     *
     * Null pre-open / post-close bounds mean the segment has no such phase modelled, not that it
     * has one of zero length.
     */
    data class SessionWindows(
        val preOpenStart: LocalTime?,
        val regularOpen: LocalTime,
        val regularClose: LocalTime,
        val postCloseStart: LocalTime?,
        val postCloseEnd: LocalTime?
    ) {
        /**
         * Phase containing [time], with the same inclusive bounds [isMarketOpen] has always used:
         * the instant of the open and the instant of the close both count as [SessionPhase.REGULAR].
         * Regular is tested first, so a post-close window that starts exactly at the close (US
         * after-hours at 16:00 ET) does not steal the closing instant from the regular session.
         */
        fun phaseAt(time: LocalTime): SessionPhase {
            if (!time.isBefore(regularOpen) && !time.isAfter(regularClose)) return SessionPhase.REGULAR
            if (preOpenStart != null && !time.isBefore(preOpenStart) && time.isBefore(regularOpen)) {
                return SessionPhase.PRE_OPEN
            }
            if (postCloseStart != null && postCloseEnd != null &&
                !time.isBefore(postCloseStart) && !time.isAfter(postCloseEnd)
            ) {
                return SessionPhase.POST_CLOSE
            }
            return SessionPhase.CLOSED
        }

        /** Earliest time of day the segment accepts anything, extended hours included. */
        val extendedOpen: LocalTime get() = preOpenStart ?: regularOpen

        /** Latest time of day the segment accepts anything, extended hours included. */
        val extendedClose: LocalTime get() = postCloseEnd ?: regularClose
    }

    /**
     * Phase layout for [segment] on the day containing [timestampMillis].
     *
     * The timestamp is needed because MCX's close is not a constant (see [MCX_CLOSE_US_DST]); the
     * other segments ignore it.
     */
    fun sessionWindows(segment: MarketSegment?, timestampMillis: Long): SessionWindows =
        when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> SessionWindows(
                preOpenStart = INDIA_PRE_OPEN_START,
                regularOpen = sessionOpen(segment),
                regularClose = sessionClose(segment),
                postCloseStart = INDIA_POST_CLOSE_START,
                postCloseEnd = INDIA_POST_CLOSE_END
            )
            MarketSegment.MCX -> SessionWindows(
                // MCX's pre-open is not modelled here: nothing in the app reads a pre-open MCX
                // price, and inventing a window would make `phaseAt` claim more than it knows.
                preOpenStart = null,
                regularOpen = sessionOpen(segment),
                regularClose = if (isUsDaylightSaving(timestampMillis)) {
                    MCX_CLOSE_US_DST
                } else {
                    MCX_CLOSE_US_STANDARD
                },
                postCloseStart = null,
                postCloseEnd = null
            )
            MarketSegment.US_STOCK -> SessionWindows(
                preOpenStart = US_PRE_MARKET_START,
                regularOpen = sessionOpen(segment),
                regularClose = sessionClose(segment),
                postCloseStart = sessionClose(segment),
                postCloseEnd = US_AFTER_HOURS_END
            )
            // CRYPTO and FOREX are continuous books with no auction either side, so the regular
            // window spans the whole day and the weekend check in `phaseAt` does the rest. FOREX's
            // real week boundary is Sunday/Friday 17:00 ET; that lives in
            // [com.example.domain.engine.MarketClock.isMarketSessionOpen] and is not duplicated
            // here, so that this object keeps agreeing with its own `isMarketOpen`.
            else -> SessionWindows(
                preOpenStart = null,
                regularOpen = sessionOpen(segment),
                regularClose = sessionClose(segment),
                postCloseStart = null,
                postCloseEnd = null
            )
        }

    /** Which phase of its trading day [segment] is in at [timestampMillis]. */
    fun phaseAt(timestampMillis: Long, segment: MarketSegment?): SessionPhase {
        if (segment == null || segment == MarketSegment.CRYPTO) return SessionPhase.REGULAR
        if (isWeekend(timestampMillis, segment)) return SessionPhase.CLOSED
        val t = Instant.ofEpochMilli(timestampMillis).atZone(zoneFor(segment)).toLocalTime()
        return sessionWindows(segment, timestampMillis).phaseAt(t)
    }

    /**
     * Earliest / latest time of day [segment] accepts anything on the day containing
     * [timestampMillis], extended hours included.
     *
     * Separate from [sessionOpen] / [sessionClose] on purpose. These are the boundaries of
     * *attention*; those two are the boundaries of the regular session that position management is
     * timed against. A positional trade must not be carried into a post-close auction or a thin
     * after-hours book just because the venue is still accepting orders.
     */
    fun extendedOpen(segment: MarketSegment?, timestampMillis: Long): LocalTime =
        sessionWindows(segment, timestampMillis).extendedOpen

    fun extendedClose(segment: MarketSegment?, timestampMillis: Long): LocalTime =
        sessionWindows(segment, timestampMillis).extendedClose

    /**
     * True when [segment] is in any phase that accepts orders, pre-open and post-close included.
     *
     * This is the "should I be looking now" question. [isMarketOpen] is the "may I trade this
     * normally" one and stays regular-session-only.
     */
    fun isExtendedSessionOpen(timestampMillis: Long, segment: MarketSegment?): Boolean =
        phaseAt(timestampMillis, segment) != SessionPhase.CLOSED

    /** Offset (ms after UTC midnight) at which intraday bars of this segment are anchored. */
    private fun intradayAnchorMillis(segment: MarketSegment?): Long = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> (3 * 60 + 45) * MINUTE // 09:15 IST = 03:45 UTC
        MarketSegment.MCX -> (3 * 60 + 30) * MINUTE // 09:00 IST = 03:30 UTC
        else -> 0L
    }

    /** Calendar-correct start of the bar containing [timestampMillis]. */
    fun bucketStart(tf: Timeframe, timestampMillis: Long, segment: MarketSegment? = null): Long {
        return when (tf) {
            Timeframe.D1 -> {
                val zone = zoneFor(segment)
                Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalDate()
                    .atStartOfDay(zone).toInstant().toEpochMilli()
            }
            Timeframe.W1 -> {
                val zone = zoneFor(segment)
                Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    .atStartOfDay(zone).toInstant().toEpochMilli()
            }
            Timeframe.MN1 -> {
                val zone = zoneFor(segment)
                Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalDate()
                    .withDayOfMonth(1)
                    .atStartOfDay(zone).toInstant().toEpochMilli()
            }
            Timeframe.Q1 -> {
                val zone = zoneFor(segment)
                val date = Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalDate()
                date.withDayOfMonth(1).minusMonths(((date.monthValue - 1) % 3).toLong())
                    .atStartOfDay(zone).toInstant().toEpochMilli()
            }
            else -> {
                // Anchored at each day's open, not the epoch: a 75- or 125-minute bar does not
                // divide a day, so an epoch anchor would start every session 15 or 65 minutes
                // later than the day before. For bars that do divide a day (1m … 4H) this gives
                // exactly the same buckets as before.
                val dur = tf.durationMillis
                val dayStart = Math.floorDiv(timestampMillis, DAY_MILLIS) * DAY_MILLIS
                val anchor = dayStart + intradayAnchorMillis(segment)
                // 75m and 125m bars end exactly at the 15:30 close, so a print stamped 15:30
                // (Angel One history has one) joins the session's last bar instead of opening
                // a stub bar of its own.
                var t = timestampMillis
                if ((tf == Timeframe.M75 || tf == Timeframe.M125) &&
                    (segment == MarketSegment.NSE || segment == MarketSegment.BSE)
                ) {
                    val close = dayStart + NSE_CLOSE_UTC_MILLIS
                    if (t >= close) t = close - 1
                }
                Math.floorDiv(t - anchor, dur) * dur + anchor
            }
        }
    }

    /** Trading-day key (epoch day in the segment's zone) used to reset session VWAP / ORB. */
    fun sessionDayKey(timestampMillis: Long, segment: MarketSegment?): Long {
        return Instant.ofEpochMilli(timestampMillis).atZone(zoneFor(segment)).toLocalDate().toEpochDay()
    }

    /**
     * The trailing run of [candles] that share the last bar's trading day — the current session.
     *
     * This is the window a session VWAP has to be computed over. Code that wants "today" and
     * reaches for `takeLast(60)` instead gets a bar count, which on M15 is about two sessions and
     * on H1 about nine. Scans back from the end, so it costs one session, not the whole history.
     *
     * A null [segment] keys days in UTC. That still groups every regular session correctly — NSE,
     * BSE and MCX run inside one UTC day, and so does the US cash session — which is why the
     * segment-less callers (the backtester, tests) are left on it.
     */
    fun currentSessionBars(candles: List<Candle>, segment: MarketSegment?): List<Candle> {
        if (candles.isEmpty()) return candles
        val day = sessionDayKey(candles.last().timestamp.toEpochMilli(), segment)
        var start = candles.lastIndex
        while (start > 0 && sessionDayKey(candles[start - 1].timestamp.toEpochMilli(), segment) == day) {
            start--
        }
        return candles.subList(start, candles.size)
    }

    fun isWeekend(timestampMillis: Long, segment: MarketSegment?): Boolean {
        if (segment == null || segment == MarketSegment.CRYPTO) return false
        // Evaluated in the segment's own zone, so Friday's US session does not look like Saturday.
        val dow = Instant.ofEpochMilli(timestampMillis).atZone(zoneFor(segment)).dayOfWeek
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY
    }

    /**
     * True only during the **regular** session — pre-open auctions and post-close / extended-hours
     * windows are not "open" here.
     *
     * Its one production caller builds an opening range and a session VWAP out of the bars it keeps
     * ([com.example.domain.signal.evaluators.IntradayOrbVwapEvaluator]), and an opening range that
     * includes pre-market prints is not an opening range. Use [isExtendedSessionOpen] for the
     * weaker "the venue is accepting orders" question.
     *
     * Delegating to [phaseAt] rather than re-deriving the window matters for exactly one case: MCX
     * outside US daylight saving, where the book really does run to 23:55 and the old fixed 23:30
     * bound discarded the last 25 minutes of genuine session bars.
     */
    fun isMarketOpen(timestampMillis: Long, segment: MarketSegment?): Boolean =
        phaseAt(timestampMillis, segment) == SessionPhase.REGULAR

    data class KillZone(val name: String, val start: LocalTime, val end: LocalTime, val zone: ZoneId) {
        fun contains(timestampMillis: Long): Boolean {
            val t = Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalTime()
            return if (start <= end) !t.isBefore(start) && t.isBefore(end) else !t.isBefore(start) || t.isBefore(end)
        }

        val labelIst: String get() = "$name (${start}–${end} ${zoneSuffix()})"

        private fun zoneSuffix(): String = when (zone) {
            IST -> "IST"
            NEW_YORK -> "ET"
            else -> "UTC"
        }
    }

    /**
     * ICT-style kill zones adapted per market:
     *  - NSE/BSE: Opening drive, Lunch/European open, Closing hour.
     *  - MCX: Morning, London open, New York open (energy/metals react to COMEX/NYMEX).
     *  - Crypto: Asia, London, New York (in UTC).
     */
    fun killZones(segment: MarketSegment?): List<KillZone> = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> listOf(
            KillZone("Opening Drive", LocalTime.of(9, 15), LocalTime.of(10, 30), IST),
            KillZone("Europe Open", LocalTime.of(13, 0), LocalTime.of(14, 0), IST),
            KillZone("Closing Hour", LocalTime.of(14, 30), LocalTime.of(15, 15), IST)
        )
        MarketSegment.MCX -> listOf(
            KillZone("Morning", LocalTime.of(9, 0), LocalTime.of(10, 30), IST),
            KillZone("London Open", LocalTime.of(13, 30), LocalTime.of(15, 30), IST),
            KillZone("New York Open", LocalTime.of(18, 30), LocalTime.of(21, 0), IST)
        )
        MarketSegment.US_STOCK, MarketSegment.FOREX -> listOf(
            KillZone("London Open", LocalTime.of(3, 0), LocalTime.of(5, 0), NEW_YORK),
            KillZone("NY Open", LocalTime.of(9, 30), LocalTime.of(11, 0), NEW_YORK),
            KillZone("NY Close", LocalTime.of(14, 30), LocalTime.of(16, 0), NEW_YORK)
        )
        else -> listOf(
            KillZone("Asia", LocalTime.of(0, 0), LocalTime.of(3, 0), ZoneOffset.UTC),
            KillZone("London", LocalTime.of(7, 0), LocalTime.of(10, 0), ZoneOffset.UTC),
            KillZone("New York", LocalTime.of(12, 0), LocalTime.of(15, 0), ZoneOffset.UTC)
        )
    }

    fun activeKillZone(timestampMillis: Long, segment: MarketSegment?): KillZone? =
        killZones(segment).firstOrNull { it.contains(timestampMillis) }
}
