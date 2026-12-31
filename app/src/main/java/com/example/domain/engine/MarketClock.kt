package com.example.domain.engine

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.CustomSquareOffConfig
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.ValidityType
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

object MarketClock {
    val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

    /**
     * US equities are scheduled in exchange local time, so their boundaries must be evaluated in
     * America/New_York. Pinning them to fixed IST clock times (19:00–01:30 IST) is only right
     * during US daylight saving — from early November to mid March the same session is
     * 20:00–02:30 IST, and every fixed-IST check silently drifts by an hour.
     */
    val NEW_YORK_ZONE: ZoneId = ZoneId.of("America/New_York")
    val INDIA_MARKET_OPEN_TIME: LocalTime = LocalTime.of(9, 15)
    val INTRADAY_SQUARE_OFF_TIME: LocalTime = LocalTime.of(15, 15)
    val SESSION_CLOSE_TIME: LocalTime = LocalTime.of(15, 30)
    val OPTIONS_SQUARE_OFF_TIME: LocalTime = LocalTime.of(15, 40)
    val OPTIONS_SESSION_CLOSE_TIME: LocalTime = LocalTime.of(15, 45)
    val MCX_OPEN_TIME: LocalTime = LocalTime.of(9, 0)
    val MCX_SESSION_CLOSE_TIME: LocalTime = LocalTime.of(23, 30)
    val MCX_SQUARE_OFF_TIME: LocalTime = LocalTime.of(23, 15)

    /** US cash session in exchange local time (America/New_York). */
    val US_SESSION_OPEN_ET: LocalTime = LocalTime.of(9, 30)
    val US_SQUARE_OFF_ET: LocalTime = LocalTime.of(15, 45)
    val US_SESSION_CLOSE_ET: LocalTime = LocalTime.of(16, 0)

    /** 24x5 / 24x7 books (FOREX, CRYPTO) roll their intraday book over just before IST midnight. */
    val CONTINUOUS_BOOK_SQUARE_OFF_TIME: LocalTime = LocalTime.of(23, 55)

    /** FX week in New York time: Sunday 17:00 ET open through Friday 17:00 ET close. */
    val FX_WEEK_BOUNDARY_ET: LocalTime = LocalTime.of(17, 0)

    private val dateFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)
    private val shortTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)

    fun nowIst(nowMillis: Long = System.currentTimeMillis()): ZonedDateTime {
        return Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE)
    }

    fun currentIstDate(nowMillis: Long = System.currentTimeMillis()): LocalDate {
        return nowIst(nowMillis).toLocalDate()
    }

    /** Same instant seen from the US exchange floor; handles EST/EDT automatically. */
    fun nowNewYork(nowMillis: Long = System.currentTimeMillis()): ZonedDateTime {
        return Instant.ofEpochMilli(nowMillis).atZone(NEW_YORK_ZONE)
    }

    fun isIntradaySquareOffTime(
        segment: MarketSegment,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = isIntradaySquareOffTime(segment, InstrumentType.STOCK, nowMillis)

    /**
     * Auto square-off window for INTRADAY positions, per segment.
     *
     * Every branch here must agree with [intradaySquareOffLabel] and [sessionWindowLabel], which is
     * what the order ticket shows the user. US_STOCK and FOREX used to fall through to the India
     * Equity branch, so US and FX intraday positions were squared off at 15:15 IST — hours before
     * the US session even opens — while the UI promised a US close / 23:55 IST.
     */
    fun isIntradaySquareOffTime(
        segment: MarketSegment,
        instrumentType: InstrumentType,
        nowMillis: Long = System.currentTimeMillis(),
        customSquareOff: CustomSquareOffConfig? = null
    ): Boolean {
        val time = nowIst(nowMillis).toLocalTime()
        return when (segment) {
            // Continuous books: roll the intraday book over just before IST midnight.
            MarketSegment.CRYPTO, MarketSegment.FOREX -> time >= CONTINUOUS_BOOK_SQUARE_OFF_TIME
            MarketSegment.MCX -> time >= MCX_SQUARE_OFF_TIME && time <= MCX_SESSION_CLOSE_TIME
            // Last 15 minutes of the US cash session, read on the New York clock.
            MarketSegment.US_STOCK -> {
                val ny = nowNewYork(nowMillis)
                isWeekday(ny.dayOfWeek) &&
                    ny.toLocalTime() >= US_SQUARE_OFF_ET &&
                    ny.toLocalTime() <= US_SESSION_CLOSE_ET
            }
            MarketSegment.NSE, MarketSegment.BSE -> {
                val custom = customSquareOff?.takeIf { it.enabled }?.sanitized()
                if (instrumentType == InstrumentType.OPTIONS) {
                    val start = custom?.toIndiaOptionsLocalTime() ?: OPTIONS_SQUARE_OFF_TIME
                    time >= start && time <= OPTIONS_SESSION_CLOSE_TIME
                } else {
                    val start = custom?.toIndiaEqLocalTime() ?: INTRADAY_SQUARE_OFF_TIME
                    time >= start && time <= SESSION_CLOSE_TIME
                }
            }
        }
    }

    fun isMarketSessionOpen(
        segment: MarketSegment,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (segment == MarketSegment.CRYPTO) return true
        val ist = nowIst(nowMillis)
        val time = ist.toLocalTime()

        // The two overnight books below are scheduled on the New York clock. Deciding them in IST
        // both drifts with US daylight saving and mislabels the post-midnight IST tail of a US
        // session as "the weekend".
        if (segment == MarketSegment.US_STOCK) {
            val ny = nowNewYork(nowMillis)
            val nyTime = ny.toLocalTime()
            return isWeekday(ny.dayOfWeek) &&
                !nyTime.isBefore(US_SESSION_OPEN_ET) &&
                !nyTime.isAfter(US_SESSION_CLOSE_ET)
        }
        if (segment == MarketSegment.FOREX) {
            val ny = nowNewYork(nowMillis)
            val nyTime = ny.toLocalTime()
            return when (ny.dayOfWeek) {
                DayOfWeek.SATURDAY -> false
                DayOfWeek.SUNDAY -> !nyTime.isBefore(FX_WEEK_BOUNDARY_ET)
                DayOfWeek.FRIDAY -> nyTime.isBefore(FX_WEEK_BOUNDARY_ET)
                else -> true
            }
        }

        if (!isWeekday(ist.dayOfWeek)) return false
        return when (segment) {
            MarketSegment.MCX -> !time.isBefore(MCX_OPEN_TIME) && !time.isAfter(MCX_SESSION_CLOSE_TIME)
            MarketSegment.NSE, MarketSegment.BSE -> {
                val close = if (instrumentType == InstrumentType.OPTIONS) {
                    OPTIONS_SQUARE_OFF_TIME
                } else {
                    INTRADAY_SQUARE_OFF_TIME
                }
                !time.isBefore(INDIA_MARKET_OPEN_TIME) && !time.isAfter(close)
            }
            MarketSegment.CRYPTO, MarketSegment.US_STOCK, MarketSegment.FOREX -> true
        }
    }

    /**
     * True when the underlying exchange's continuous trading session is actively open for live
     * quotes and signal/setup generation.
     *
     * Delegates to [SessionCalendar.isOpenForSignals] as the single source of truth:
     * - NSE / BSE (effective 7 Dec 2026, non-holiday weekdays only):
     *   - Cash / index spot (`STOCK`): 09:15 <= t < 15:30 IST (CAS 15:30–15:40 & post-close excluded)
     *   - Equity F&O (`FUTURES` / `OPTIONS`, non-expiring index deriv): 09:15 <= t < 15:45 IST
     *   - Expiring index derivatives: 09:15 <= t < 15:30 IST
     * - MCX: weekdays 09:00–23:30 IST (unchanged)
     * - US_STOCK: weekdays 09:30–16:00 America/New_York (unchanged)
     * - FOREX: Sunday 17:00 ET – Friday 17:00 ET (unchanged)
     * - CRYPTO: 24/7 (unchanged)
     */
    fun isExchangeOpenForSignals(
        segment: MarketSegment,
        nowMillis: Long = System.currentTimeMillis(),
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isExpiringIndexDerivative: Boolean = false
    ): Boolean = SessionCalendar.isOpenForSignals(
        segment = segment,
        timestampMillis = nowMillis,
        instrumentType = instrumentType,
        isExpiringIndexDerivative = isExpiringIndexDerivative
    )

    /** Maps Angel One exchange codes (NSE/NFO/BSE/BFO/MCX) to whether that exchange is open. */
    fun isAngelExchangeOpen(
        exchange: String,
        nowMillis: Long = System.currentTimeMillis(),
        isExpiringIndexDerivative: Boolean = false
    ): Boolean {
        val (segment, instType) = when (exchange.trim().uppercase()) {
            "NSE" -> MarketSegment.NSE to InstrumentType.STOCK
            "NFO" -> MarketSegment.NSE to InstrumentType.FUTURES
            "BSE" -> MarketSegment.BSE to InstrumentType.STOCK
            "BFO" -> MarketSegment.BSE to InstrumentType.FUTURES
            "MCX" -> MarketSegment.MCX to InstrumentType.FUTURES
            else -> return false
        }
        return isExchangeOpenForSignals(
            segment = segment,
            nowMillis = nowMillis,
            instrumentType = instType,
            isExpiringIndexDerivative = isExpiringIndexDerivative
        )
    }

    private fun isWeekday(day: DayOfWeek): Boolean =
        day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY

    fun intradaySquareOffLabel(
        segment: MarketSegment,
        instrumentType: InstrumentType,
        customSquareOff: CustomSquareOffConfig? = null
    ): String {
        val custom = customSquareOff?.takeIf { it.enabled }?.sanitized()
        return when (segment) {
            MarketSegment.CRYPTO -> "23:55 IST (24/7)"
            MarketSegment.MCX -> "23:15 IST"
            MarketSegment.NSE, MarketSegment.BSE ->
                if (instrumentType == InstrumentType.OPTIONS) {
                    custom?.formatOptLabel() ?: "15:40 IST (Options)"
                } else {
                    custom?.formatEqLabel() ?: "15:15 IST"
                }
            MarketSegment.US_STOCK -> "15:45 ET (US Close)"
            MarketSegment.FOREX -> "23:55 IST (24/5 FX)"
        }
    }

    fun sessionWindowLabel(segment: MarketSegment, instrumentType: InstrumentType): String {
        return when (segment) {
            MarketSegment.CRYPTO -> "24/7 Live"
            MarketSegment.MCX -> "09:00–23:30 IST"
            MarketSegment.NSE, MarketSegment.BSE ->
                if (instrumentType == InstrumentType.OPTIONS) "09:15–15:40 IST" else "09:15–15:15 IST"
            MarketSegment.US_STOCK -> "09:30–16:00 ET (US)"
            MarketSegment.FOREX -> "24/5 FX Global"
        }
    }

    fun computeExpiryMillis(
        validityType: ValidityType,
        segment: MarketSegment,
        gttDays: Int = 7,
        gtdDateMillis: Long? = null,
        nowMillis: Long = System.currentTimeMillis(),
        instrumentType: InstrumentType = InstrumentType.STOCK
    ): Long {
        val istNow = nowIst(nowMillis)
        // US DAY orders expire at the New York close of the session they were placed in.
        if (validityType == ValidityType.DAY && segment == MarketSegment.US_STOCK) {
            val ny = nowNewYork(nowMillis)
            var closeNy = ny.toLocalDate().atTime(US_SESSION_CLOSE_ET).atZone(NEW_YORK_ZONE)
            if (closeNy.toInstant().toEpochMilli() <= nowMillis) {
                closeNy = closeNy.plusDays(1)
            }
            return closeNy.toInstant().toEpochMilli()
        }
        val closeTime = when (segment) {
            MarketSegment.MCX -> MCX_SESSION_CLOSE_TIME
            MarketSegment.CRYPTO, MarketSegment.FOREX -> LocalTime.of(23, 59, 59)
            MarketSegment.US_STOCK -> LocalTime.of(23, 59, 59)
            MarketSegment.NSE, MarketSegment.BSE ->
                if (instrumentType == InstrumentType.OPTIONS) OPTIONS_SQUARE_OFF_TIME else INTRADAY_SQUARE_OFF_TIME
        }
        return when (validityType) {
            ValidityType.DAY -> {
                var closeZdt = istNow.toLocalDate().atTime(closeTime).atZone(IST_ZONE)
                if (closeZdt.toInstant().toEpochMilli() <= nowMillis) {
                    closeZdt = closeZdt.plusDays(1)
                }
                closeZdt.toInstant().toEpochMilli()
            }
            ValidityType.GTT -> {
                val clampedDays = gttDays.coerceIn(1, 365)
                nowMillis + TimeUnit.DAYS.toMillis(clampedDays.toLong())
            }
            ValidityType.GTD -> {
                val pickedDate: LocalDate = if (gtdDateMillis != null) {
                    Instant.ofEpochMilli(gtdDateMillis).atZone(IST_ZONE).toLocalDate()
                } else {
                    istNow.toLocalDate().plusDays(1)
                }
                pickedDate.atTime(closeTime).atZone(IST_ZONE).toInstant().toEpochMilli()
            }
        }
    }

    fun formatIstDate(millis: Long): String {
        return Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(dateFormatter)
    }

    fun formatIstTime(millis: Long): String {
        return Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(timeFormatter)
    }

    fun formatIstDateTime(millis: Long): String {
        return Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(dateTimeFormatter)
    }

    fun formatIstShortTime(millis: Long): String {
        return Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(shortTimeFormatter)
    }

    fun formatCurrentIstClock(nowMillis: Long = System.currentTimeMillis()): String {
        return "${nowIst(nowMillis).format(timeFormatter)} IST"
    }
}
