package com.example.domain.orderflow

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle

/**
 * Pure-Kotlin engine computing per-bar Delta (`askVolume - bidVolume`) and session-resetting
 * Cumulative Volume Delta (CVD) across the visible chart range.
 *
 * CVD resets to `0.0` at each new exchange trading session determined by
 * [SessionCalendar.sessionDayKey].
 */
object OrderflowDeltaEngine {

    /**
     * Computes the Delta histogram and session-resetting CVD series from aggregated [FootprintBar]s.
     */
    fun computeFromFootprint(
        bars: List<FootprintBar>,
        segment: MarketSegment?
    ): List<DeltaCvdPoint> {
        if (bars.isEmpty()) return emptyList()
        val sorted = bars.sortedBy { it.barStartMillis }
        val points = ArrayList<DeltaCvdPoint>(sorted.size)
        var runningCvd = 0.0
        var previousSessionDay: Long? = null

        for (bar in sorted) {
            val sessionDay = SessionCalendar.sessionDayKey(bar.barStartMillis, segment)
            val isNewSession = previousSessionDay != null && sessionDay != previousSessionDay
            if (isNewSession) {
                runningCvd = 0.0
            }
            runningCvd += bar.delta
            points += DeltaCvdPoint(
                barStartMillis = bar.barStartMillis,
                delta = bar.delta,
                cvd = runningCvd,
                sessionReset = previousSessionDay == null || isNewSession,
                isEstimated = bar.isAggressorEstimated
            )
            previousSessionDay = sessionDay
        }
        return points
    }

    /**
     * Computes Delta and session-resetting CVD directly from OHLCV [Candle]s.
     *
     * When `candle.delta` is present (e.g. live Binance trade stream), uses exact net aggressor delta
     * (`isEstimated = false`). Otherwise estimates per-bar delta using directional bar placement
     * `volume * ((close - open) / (high - low))` and sets `isEstimated = true`.
     */
    fun computeFromCandles(
        candles: List<Candle>,
        segment: MarketSegment?
    ): List<DeltaCvdPoint> {
        if (candles.isEmpty()) return emptyList()
        val sorted = candles.sortedBy { it.timestamp.toEpochMilli() }
        val points = ArrayList<DeltaCvdPoint>(sorted.size)
        var runningCvd = 0.0
        var previousSessionDay: Long? = null

        for (candle in sorted) {
            val ts = candle.timestamp.toEpochMilli()
            val sessionDay = SessionCalendar.sessionDayKey(ts, segment)
            val isNewSession = previousSessionDay != null && sessionDay != previousSessionDay
            if (isNewSession) {
                runningCvd = 0.0
            }
            val exact = candle.delta
            val estimated = exact == null
            val barDelta = exact ?: estimateBarDelta(candle)
            runningCvd += barDelta
            points += DeltaCvdPoint(
                barStartMillis = ts,
                delta = barDelta,
                cvd = runningCvd,
                sessionReset = previousSessionDay == null || isNewSession,
                isEstimated = estimated
            )
            previousSessionDay = sessionDay
        }
        return points
    }

    private fun estimateBarDelta(candle: Candle): Double {
        val range = candle.high - candle.low
        if (range <= 1e-9 || candle.volume <= 0.0) return 0.0
        val directionalRatio = ((candle.close - candle.open) / range).coerceIn(-1.0, 1.0)
        return candle.volume * directionalRatio
    }
}
