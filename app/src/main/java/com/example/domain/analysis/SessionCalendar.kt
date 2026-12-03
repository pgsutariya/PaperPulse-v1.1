package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Timeframe
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/**
 * Exchange-aware session calendar used for candle bucketing, session VWAP resets,
 * pivots (previous session HLC) and ICT kill zones.
 *
 *  - NSE / BSE cash & F&O: 09:15–15:30 IST, Mon–Fri. Intraday bars anchored at 09:15 IST.
 *  - MCX: 09:00–23:30 IST, Mon–Fri. Intraday bars anchored at 09:00 IST.
 *  - CRYPTO: 24x7, UTC day (matches Binance candles).
 *  - US_STOCK / FOREX: 09:30–16:00 America/New_York, Mon–Fri, New York day.
 */
object SessionCalendar {
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
    private const val MINUTE = 60_000L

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

    /** Session open, expressed in [zoneFor] of the same segment. */
    fun sessionOpen(segment: MarketSegment?): LocalTime = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> LocalTime.of(9, 15)
        MarketSegment.MCX -> LocalTime.of(9, 0)
        MarketSegment.US_STOCK -> LocalTime.of(9, 30)
        else -> LocalTime.MIDNIGHT
    }

    /** Session close, expressed in [zoneFor] of the same segment. */
    fun sessionClose(segment: MarketSegment?): LocalTime = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> LocalTime.of(15, 30)
        MarketSegment.MCX -> LocalTime.of(23, 30)
        MarketSegment.US_STOCK -> LocalTime.of(16, 0)
        else -> LocalTime.of(23, 59, 59)
    }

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
            else -> {
                val dur = tf.durationMillis
                val anchor = intradayAnchorMillis(segment)
                Math.floorDiv(timestampMillis - anchor, dur) * dur + anchor
            }
        }
    }

    /** Trading-day key (epoch day in the segment's zone) used to reset session VWAP / ORB. */
    fun sessionDayKey(timestampMillis: Long, segment: MarketSegment?): Long {
        return Instant.ofEpochMilli(timestampMillis).atZone(zoneFor(segment)).toLocalDate().toEpochDay()
    }

    fun isWeekend(timestampMillis: Long, segment: MarketSegment?): Boolean {
        if (segment == null || segment == MarketSegment.CRYPTO) return false
        // Evaluated in the segment's own zone, so Friday's US session does not look like Saturday.
        val dow = Instant.ofEpochMilli(timestampMillis).atZone(zoneFor(segment)).dayOfWeek
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY
    }

    fun isMarketOpen(timestampMillis: Long, segment: MarketSegment?): Boolean {
        if (segment == null || segment == MarketSegment.CRYPTO) return true
        if (isWeekend(timestampMillis, segment)) return false
        val t = Instant.ofEpochMilli(timestampMillis).atZone(zoneFor(segment)).toLocalTime()
        return !t.isBefore(sessionOpen(segment)) && !t.isAfter(sessionClose(segment))
    }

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
