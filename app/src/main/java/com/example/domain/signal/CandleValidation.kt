package com.example.domain.signal

import com.example.domain.analysis.SessionCalendar
import com.example.domain.analysis.SessionPhase
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import java.time.Instant
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.min

enum class TickRejectionReason {
    NON_FINITE_PRICE,
    NON_POSITIVE_PRICE,
    MISSING_EXCHANGE_TIMESTAMP,
    FUTURE_TIMESTAMP,
    INVALID_EXCHANGE_OR_TOKEN,
    PRE_OPEN_WINDOW,
    CLOSING_AUCTION_WINDOW,
    POST_CLOSE_WINDOW,
    OUT_OF_SESSION,
    OUT_OF_ORDER_TICK
}

sealed interface TickValidationResult {
    data object Valid : TickValidationResult
    data class Rejected(val reason: TickRejectionReason, val detail: String) : TickValidationResult
}

data class MissingCandleRange(
    val fromMillis: Long,
    val toMillis: Long,
    val missingBuckets: Int
)

/**
 * Pure validation, anomaly logging, merge/dedupe, and gap-detection helpers shared by
 * [com.example.data.signal.CandleAggregator] and all chart pipelines.
 *
 * Principle: NEVER reject or clip a genuine large market move. Reject ONLY provably invalid
 * ticks (non-finite / non-positive prices, missing/future exchange timestamps, cross-token
 * mismatches, and non-continuous auction/closed-session prints), and log every rejection.
 */
object CandleValidation {

    /** Maximum tolerated forward clock skew between exchange timestamp and device clock. */
    const val MAX_FUTURE_SKEW_MS = 120_000L

    fun validateTick(
        symbol: String,
        price: Double,
        exchangeTimestampMillis: Long,
        segment: MarketSegment?,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        nowMillis: Long = System.currentTimeMillis(),
        expectedExchangeToken: String? = null,
        actualExchangeToken: String? = null,
        allowOutOfSession: Boolean = false
    ): TickValidationResult {
        if (!price.isFinite()) {
            return TickValidationResult.Rejected(
                TickRejectionReason.NON_FINITE_PRICE,
                "symbol=$symbol price=$price"
            )
        }
        if (price <= 0.0) {
            return TickValidationResult.Rejected(
                TickRejectionReason.NON_POSITIVE_PRICE,
                "symbol=$symbol price=$price"
            )
        }
        if (exchangeTimestampMillis <= 0L) {
            return TickValidationResult.Rejected(
                TickRejectionReason.MISSING_EXCHANGE_TIMESTAMP,
                "symbol=$symbol ts=$exchangeTimestampMillis"
            )
        }
        if (nowMillis > 0L && exchangeTimestampMillis > nowMillis + MAX_FUTURE_SKEW_MS) {
            return TickValidationResult.Rejected(
                TickRejectionReason.FUTURE_TIMESTAMP,
                "symbol=$symbol ts=$exchangeTimestampMillis now=$nowMillis"
            )
        }
        if (!expectedExchangeToken.isNullOrBlank() &&
            !actualExchangeToken.isNullOrBlank() &&
            !expectedExchangeToken.equals(actualExchangeToken, ignoreCase = true)
        ) {
            return TickValidationResult.Rejected(
                TickRejectionReason.INVALID_EXCHANGE_OR_TOKEN,
                "symbol=$symbol expected=$expectedExchangeToken actual=$actualExchangeToken"
            )
        }

        if (!allowOutOfSession && segment != null && segment != MarketSegment.CRYPTO) {
            if (SessionCalendar.isClosingAuctionWindow(exchangeTimestampMillis, segment) &&
                instrumentType != InstrumentType.FUTURES && instrumentType != InstrumentType.OPTIONS
            ) {
                return TickValidationResult.Rejected(
                    TickRejectionReason.CLOSING_AUCTION_WINDOW,
                    "symbol=$symbol segment=$segment ts=$exchangeTimestampMillis"
                )
            }
            if (!SessionCalendar.isOpenForSignals(segment, exchangeTimestampMillis, instrumentType)) {
                val phase = SessionCalendar.phaseAt(exchangeTimestampMillis, segment)
                val reason = when (phase) {
                    SessionPhase.PRE_OPEN -> TickRejectionReason.PRE_OPEN_WINDOW
                    SessionPhase.POST_CLOSE -> TickRejectionReason.POST_CLOSE_WINDOW
                    else -> {
                        if (segment == MarketSegment.NSE || segment == MarketSegment.BSE) {
                            val t = Instant.ofEpochMilli(exchangeTimestampMillis).atZone(SessionCalendar.IST).toLocalTime()
                            if (!t.isBefore(LocalTime.of(15, 30)) && t.isBefore(LocalTime.of(15, 40))) {
                                TickRejectionReason.CLOSING_AUCTION_WINDOW
                            } else {
                                TickRejectionReason.OUT_OF_SESSION
                            }
                        } else {
                            TickRejectionReason.OUT_OF_SESSION
                        }
                    }
                }
                return TickValidationResult.Rejected(
                    reason,
                    "symbol=$symbol segment=$segment phase=$phase ts=$exchangeTimestampMillis"
                )
            }
        }
        return TickValidationResult.Valid
    }

    /** True if a candle has strictly valid finite OHLC values and sane high/low bounds. */
    fun isValidCandle(c: Candle): Boolean {
        if (!c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite()) return false
        if (c.open <= 0.0 || c.high <= 0.0 || c.low <= 0.0 || c.close <= 0.0) return false
        if (c.high < c.low) return false
        if (c.volume.isNaN() || c.volume.isInfinite() || c.volume < 0.0) return false
        return c.timestamp.toEpochMilli() > 0L
    }

    /**
     * Normalizes a candle so `high >= max(open, close)` and `low <= min(open, close)` without
     * altering any genuine price range.
     */
    fun normalizeCandle(c: Candle): Candle? {
        if (!isValidCandle(c)) return null
        val hi = max(c.high, max(c.open, c.close))
        val lo = min(c.low, min(c.open, c.close))
        return if (hi == c.high && lo == c.low) c else c.copy(high = hi, low = lo)
    }

    /**
     * Merges [existing] and [incoming] candles into a strictly ascending, bucket-deduped series.
     * When both contain the same bucket timestamp, [incoming] wins if [preferIncoming] is true
     * (used when authoritative historical API backfill replaces incomplete live bars).
     */
    fun mergeCandlesPreservingValid(
        existing: List<Candle>,
        incoming: List<Candle>,
        tf: Timeframe,
        segment: MarketSegment?,
        maxBars: Int,
        preferIncoming: Boolean = true
    ): List<Candle> {
        val byBucket = LinkedHashMap<Long, Candle>(existing.size + incoming.size)
        val first = if (preferIncoming) existing else incoming
        val second = if (preferIncoming) incoming else existing

        for (raw in first) {
            val c = normalizeCandle(raw) ?: continue
            val bucket = SessionCalendar.bucketStart(tf, c.timestamp.toEpochMilli(), segment)
            byBucket[bucket] = if (c.timestamp.toEpochMilli() == bucket) c else c.copy(timestamp = Instant.ofEpochMilli(bucket))
        }
        for (raw in second) {
            val c = normalizeCandle(raw) ?: continue
            val bucket = SessionCalendar.bucketStart(tf, c.timestamp.toEpochMilli(), segment)
            byBucket[bucket] = if (c.timestamp.toEpochMilli() == bucket) c else c.copy(timestamp = Instant.ofEpochMilli(bucket))
        }

        val sorted = byBucket.entries.sortedBy { it.key }.map { it.value }
        return if (sorted.size > maxBars) sorted.takeLast(maxBars) else sorted
    }

    /**
     * Detects contiguous missing session-valid candle ranges inside `[fromMillis, toMillis]` so
     * charts and reconnect handlers can backfill exact gaps from the historical API.
     * Skips weekends, holidays, and closed hours so empty overnight/weekend windows never trigger
     * unnecessary API calls.
     */
    fun detectMissingRanges(
        existing: List<Candle>,
        tf: Timeframe,
        segment: MarketSegment?,
        fromMillis: Long,
        toMillis: Long,
        instrumentType: InstrumentType = InstrumentType.STOCK
    ): List<MissingCandleRange> {
        if (tf.isSubMinute || toMillis <= fromMillis || tf == Timeframe.MN1 || tf == Timeframe.Q1) {
            return emptyList()
        }
        val dur = tf.durationMillis
        if (dur <= 0L) return emptyList()

        val presentBuckets = HashSet<Long>(existing.size * 2)
        for (c in existing) {
            presentBuckets.add(SessionCalendar.bucketStart(tf, c.timestamp.toEpochMilli(), segment))
        }

        val startBucket = SessionCalendar.bucketStart(tf, fromMillis, segment)
        val endBucket = SessionCalendar.bucketStart(tf, toMillis, segment)
        if (endBucket < startBucket) return emptyList()

        val ranges = mutableListOf<MissingCandleRange>()
        var gapStart: Long? = null
        var gapEnd: Long = 0L
        var gapCount = 0

        var cursor = startBucket
        var iterations = 0
        while (cursor <= endBucket && iterations < MAX_GAP_SCAN_BUCKETS) {
            iterations++
            val expectedOpen = segment == null ||
                segment == MarketSegment.CRYPTO ||
                tf.durationMillis >= Timeframe.D1.durationMillis ||
                SessionCalendar.isOpenForSignals(segment, cursor, instrumentType)
            if (expectedOpen && cursor !in presentBuckets) {
                if (gapStart == null) {
                    gapStart = cursor
                    gapEnd = cursor + dur
                    gapCount = 1
                } else {
                    gapEnd = cursor + dur
                    gapCount++
                }
            } else if (gapStart != null) {
                ranges.add(MissingCandleRange(gapStart, gapEnd, gapCount))
                gapStart = null
                gapCount = 0
            }
            cursor += dur
        }
        if (gapStart != null) {
            ranges.add(MissingCandleRange(gapStart, gapEnd, gapCount))
        }
        return ranges
    }

    private const val MAX_GAP_SCAN_BUCKETS = 4_000
}
