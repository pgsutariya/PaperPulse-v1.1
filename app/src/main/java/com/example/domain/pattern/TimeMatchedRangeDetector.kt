package com.example.domain.pattern

import com.example.domain.analysis.SessionCalendar
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.time.LocalTime
import kotlin.math.abs

data class TimeMatchedRangeConfig(
    /** Manual: "Timestamp Alignment (1-Hour Chart)". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M30,
        Timeframe.H1
    ),
    /** The historical time-matched candle must be a genuine impulse, not a quiet bar. */
    val minHistoricalRangeAtrMultiple: Double = 1.30,
    /** How close price must come to the projected boundary to count as expansion into the box. */
    val boundaryAtrTolerance: Double = 0.35,
    val stopBufferAtrMultiple: Double = 0.18,
    /** Look back at most this many sessions for the time match. */
    val maxSessionsBack: Int = 5
)

/**
 * **Range Analysis / Time-Matching Strategy (17:30 / 7:30 Cycles)** — manual §6.4.
 *
 * Institutional algorithms are synchronised to clock times, session transitions and fixings. By
 * measuring the vertical span of the impulse candle that printed at a given timestamp in the
 * *previous* session and projecting it onto the current session's time-matched candle, the expansion
 * range can be anticipated and a **Reversal Box** constructed at the projected boundary.
 *
 * The manual's 17:30 European/US overlap and 07:30 Asian open are examples; this detector matches
 * the current bar's own local session time against the same local time in a previous session, so it
 * generalises to any instrument and any session clock. Local time comes from
 * [SessionCalendar.zoneFor], so NSE/MCX match on IST, crypto on UTC, and US/FX on New York.
 *
 * Entry is a counter-move order when price expands into the projected box and prints a localised
 * reversal candle; the stop sits just outside the box perimeter and the target is the originating
 * structural baseline of the impulse.
 */
class TimeMatchedRangeDetector(
    private val config: TimeMatchedRangeConfig = TimeMatchedRangeConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.TIME_MATCHED_RANGE
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class ReversalBox(
        val side: TradeSide,
        val boundary: Double,
        val boxHigh: Double,
        val boxLow: Double,
        val projectedRange: Double,
        val baseline: Double,
        val matchedIndex: Int,
        val matchedTime: LocalTime
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 10) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val box = findReversalBox(candles, context, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = box.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.TIME_MATCHED_RANGE,
            side = box.side,
            high = box.boxHigh,
            low = box.boxLow,
            startTimeMillis = last.timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = "Time-matched Reversal Box (${box.matchedTime})"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        val tolerance = avgRange * config.boundaryAtrTolerance
        val expandedIntoBox = if (isLong) {
            last.low <= box.boundary + tolerance
        } else {
            last.high >= box.boundary - tolerance
        }
        if (!expandedIntoBox) return PatternDetectionResult(zones = listOf(zone))

        val confirmed = if (isLong) {
            InstitutionalCandleFilters.hasBullishConfirmation(candles, lastIdx)
        } else {
            InstitutionalCandleFilters.hasBearishConfirmation(candles, lastIdx)
        }
        if (!confirmed) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        val stop = if (isLong) {
            minOf(box.boundary, last.low) - buffer
        } else {
            maxOf(box.boundary, last.high) + buffer
        }
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        val target1 = box.baseline
        val target2 = ManualSetupSupport.rrTarget(entry, risk, 3.0, isLong)

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.TIME_MATCHED_RANGE,
            side = box.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(57, metrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "The ${box.matchedTime} session candle of a previous session spanned " +
                    "${ManualSetupSupport.fmt(box.projectedRange)}; projected onto today's " +
                    "time-matched candle it places the Reversal Box boundary at " +
                    "${ManualSetupSupport.fmt(box.boundary)}",
                "Price expanded into the box during the designated window and printed a localised " +
                    "reversal candle",
                "Counter-move entry ${ManualSetupSupport.fmt(entry)} • SL just outside the box " +
                    "${ManualSetupSupport.fmt(stop)} • TP at the originating structural baseline " +
                    "${ManualSetupSupport.fmt(target1)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    private fun findReversalBox(
        candles: List<Candle>,
        context: PatternDetectionContext,
        avgRange: Double,
        lastIdx: Int
    ): ReversalBox? {
        val zone = SessionCalendar.zoneFor(context.segment)
        fun localTime(c: Candle): LocalTime =
            Instant.ofEpochMilli(c.timestamp.toEpochMilli()).atZone(zone).toLocalTime()
        fun dayKey(c: Candle): Long =
            SessionCalendar.sessionDayKey(c.timestamp.toEpochMilli(), context.segment)

        val last = candles[lastIdx]
        val targetTime = localTime(last)
        val currentDay = dayKey(last)

        // Most recent prior session bar printed at the same local clock time.
        var matched: Int? = null
        var sessionsSeen = 0
        var cursorDay = currentDay
        for (i in (lastIdx - 1) downTo 0) {
            val c = candles[i]
            val day = dayKey(c)
            if (day != cursorDay) {
                cursorDay = day
                sessionsSeen++
                if (sessionsSeen > config.maxSessionsBack) break
            }
            if (day != currentDay && localTime(c) == targetTime) { matched = i; break }
        }
        val matchIdx = matched ?: return null
        val historical = candles[matchIdx]
        val projectedRange = historical.high - historical.low
        if (projectedRange < avgRange * config.minHistoricalRangeAtrMultiple) return null

        // Project the historical span from the current time-matched candle's open.
        val anchor = last.open
        val upBoundary = anchor + projectedRange
        val downBoundary = anchor - projectedRange

        // Whichever direction price is expanding into is the one that gets the counter-move box.
        val expandingUp = last.high - anchor >= anchor - last.low
        return if (expandingUp) {
            val baseline = (0..lastIdx).minOfOrNull { candles[it].low } ?: return null
            ReversalBox(
                side = TradeSide.SHORT,
                boundary = upBoundary,
                boxHigh = upBoundary,
                boxLow = anchor,
                projectedRange = projectedRange,
                baseline = maxOf(baseline, anchor - projectedRange),
                matchedIndex = matchIdx,
                matchedTime = targetTime
            )
        } else {
            if (downBoundary <= 0.0) return null
            val baseline = (0..lastIdx).maxOfOrNull { candles[it].high } ?: return null
            ReversalBox(
                side = TradeSide.LONG,
                boundary = downBoundary,
                boxHigh = anchor,
                boxLow = downBoundary,
                projectedRange = projectedRange,
                baseline = minOf(baseline, anchor + projectedRange),
                matchedIndex = matchIdx,
                matchedTime = targetTime
            )
        }
    }
}
