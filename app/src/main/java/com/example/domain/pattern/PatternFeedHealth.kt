package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

/**
 * Pure-domain feed health state used by [PatternSignalEngine] to gate pattern detection.
 */
enum class PatternFeedHealth {
    LIVE,
    SIMULATED,
    DELAYED,
    FEED_LOST;

    /**
     * Pattern detection is suppressed whenever the segment feed is [DELAYED] or [FEED_LOST].
     */
    fun allowsDetection(allowSimulated: Boolean = true): Boolean = when (this) {
        LIVE -> true
        SIMULATED -> allowSimulated
        DELAYED, FEED_LOST -> false
    }
}

/**
 * Immutable closed-candle batch emitted strictly when a bar closes (never on forming ticks).
 */
data class ClosedCandleBatch(
    val symbol: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val closedCandles: List<Candle>,
    val closedBarTimestampMillis: Long = closedCandles.lastOrNull()?.timestamp?.toEpochMilli() ?: 0L
)
