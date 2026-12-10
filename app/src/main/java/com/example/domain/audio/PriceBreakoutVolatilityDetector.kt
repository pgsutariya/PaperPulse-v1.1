package com.example.domain.audio

import kotlin.math.abs

/**
 * Alert emitted when live LTP breaks above an intraday high, breaks below an intraday low,
 * or experiences a rapid price volatility spike.
 */
data class BreakoutVolatilityAlert(
    val symbol: String,
    val event: AudioCueEvent,
    val ltp: Double,
    val referenceLevel: Double,
    val movePercent: Double,
    val timestampMillis: Long,
    val summary: String
)

/**
 * Stateful, pure-Kotlin detector for live intraday high/low breakouts and rapid price
 * volatility bursts.
 *
 * - Seeds per-symbol session high/low on first sight without emitting a false startup alert.
 * - Triggers [AudioCueEvent.INTRADAY_HIGH_BREAKOUT] when LTP crosses strictly above the
 *   previous tracked intraday high (by at least [epsilon]).
 * - Triggers [AudioCueEvent.INTRADAY_LOW_BREAKDOWN] when LTP crosses strictly below the
 *   previous tracked intraday low (by at least [epsilon]).
 * - Triggers [AudioCueEvent.PRICE_VOLATILITY_SPIKE] when the rolling short-window move
 *   (`windowMs`, default 30 s) equals or exceeds [volatilityThresholdPct].
 * - Applies per-(symbol, event) cooldown ([cooldownMs]) to prevent audio spam on noisy ticks.
 */
class PriceBreakoutVolatilityDetector(
    private val windowMs: Long = 30_000L,
    private val epsilon: Double = 1e-6
) {
    private data class PriceSample(val timestampMs: Long, val price: Double)

    private data class SymbolTrack(
        var sessionHigh: Double,
        var sessionLow: Double,
        var lastLtp: Double,
        val samples: ArrayDeque<PriceSample> = ArrayDeque(),
        val lastFiredByEvent: MutableMap<AudioCueEvent, Long> = mutableMapOf()
    )

    private val tracks = mutableMapOf<String, SymbolTrack>()

    @Synchronized
    fun reset() {
        tracks.clear()
    }

    @Synchronized
    fun onTick(
        symbol: String,
        ltp: Double,
        reportedDayHigh: Double,
        reportedDayLow: Double,
        timestampMs: Long,
        volatilityThresholdPct: Double = 0.75,
        cooldownMs: Long = 45_000L
    ): List<BreakoutVolatilityAlert> {
        if (!ltp.isFinite() || ltp <= 0.0) return emptyList()

        val initialHigh = if (reportedDayHigh.isFinite() && reportedDayHigh > 0.0) {
            maxOf(reportedDayHigh, ltp)
        } else {
            ltp
        }
        val initialLow = if (reportedDayLow.isFinite() && reportedDayLow > 0.0) {
            minOf(reportedDayLow, ltp)
        } else {
            ltp
        }

        val existing = tracks[symbol]
        if (existing == null) {
            val track = SymbolTrack(
                sessionHigh = initialHigh,
                sessionLow = initialLow,
                lastLtp = ltp
            )
            track.samples.addLast(PriceSample(timestampMs, ltp))
            tracks[symbol] = track
            return emptyList()
        }

        val alerts = mutableListOf<BreakoutVolatilityAlert>()
        val prevHigh = existing.sessionHigh
        val prevLow = existing.sessionLow
        val prevLtp = existing.lastLtp

        // 1. Intraday High Breakout: LTP crosses strictly above tracked session high
        if (prevHigh > 0.0 && ltp > prevHigh + epsilon && prevLtp <= prevHigh + epsilon) {
            if (canFire(existing, AudioCueEvent.INTRADAY_HIGH_BREAKOUT, timestampMs, cooldownMs)) {
                val pct = ((ltp - prevHigh) / prevHigh) * 100.0
                alerts += BreakoutVolatilityAlert(
                    symbol = symbol,
                    event = AudioCueEvent.INTRADAY_HIGH_BREAKOUT,
                    ltp = ltp,
                    referenceLevel = prevHigh,
                    movePercent = pct,
                    timestampMillis = timestampMs,
                    summary = "$symbol broke intraday HIGH (${format2(prevHigh)} -> ${format2(ltp)})"
                )
                existing.lastFiredByEvent[AudioCueEvent.INTRADAY_HIGH_BREAKOUT] = timestampMs
            }
        }

        // 2. Intraday Low Breakdown: LTP crosses strictly below tracked session low
        if (prevLow > 0.0 && ltp < prevLow - epsilon && prevLtp >= prevLow - epsilon) {
            if (canFire(existing, AudioCueEvent.INTRADAY_LOW_BREAKDOWN, timestampMs, cooldownMs)) {
                val pct = ((ltp - prevLow) / prevLow) * 100.0
                alerts += BreakoutVolatilityAlert(
                    symbol = symbol,
                    event = AudioCueEvent.INTRADAY_LOW_BREAKDOWN,
                    ltp = ltp,
                    referenceLevel = prevLow,
                    movePercent = pct,
                    timestampMillis = timestampMs,
                    summary = "$symbol broke intraday LOW (${format2(prevLow)} -> ${format2(ltp)})"
                )
                existing.lastFiredByEvent[AudioCueEvent.INTRADAY_LOW_BREAKDOWN] = timestampMs
            }
        }

        // Update tracked intraday bounds after evaluating crossover
        existing.sessionHigh = maxOf(prevHigh, initialHigh, ltp)
        existing.sessionLow = minOf(prevLow, initialLow, ltp)
        existing.lastLtp = ltp

        // 3. Rapid Price Volatility Spike over rolling window
        existing.samples.addLast(PriceSample(timestampMs, ltp))
        val cutoff = timestampMs - windowMs
        while (existing.samples.size > 1 && existing.samples.first().timestampMs < cutoff) {
            existing.samples.removeFirst()
        }

        val threshold = volatilityThresholdPct.coerceIn(0.10, 25.0)
        if (existing.samples.size >= 2) {
            var anchor = existing.samples.first().price
            var maxAbsPct = 0.0
            var signedPct = 0.0
            for (sample in existing.samples) {
                if (sample.price <= 0.0) continue
                val pct = ((ltp - sample.price) / sample.price) * 100.0
                if (abs(pct) > maxAbsPct) {
                    maxAbsPct = abs(pct)
                    signedPct = pct
                    anchor = sample.price
                }
            }
            if (maxAbsPct >= threshold &&
                canFire(existing, AudioCueEvent.PRICE_VOLATILITY_SPIKE, timestampMs, cooldownMs)
            ) {
                val dirLabel = if (signedPct >= 0.0) "surge" else "drop"
                val sign = if (signedPct >= 0.0) "+" else ""
                alerts += BreakoutVolatilityAlert(
                    symbol = symbol,
                    event = AudioCueEvent.PRICE_VOLATILITY_SPIKE,
                    ltp = ltp,
                    referenceLevel = anchor,
                    movePercent = signedPct,
                    timestampMillis = timestampMs,
                    summary = "$symbol volatility $dirLabel ($sign${format2(signedPct)}% in ${windowMs / 1000}s)"
                )
                existing.lastFiredByEvent[AudioCueEvent.PRICE_VOLATILITY_SPIKE] = timestampMs
            }
        }

        return alerts
    }

    private fun canFire(
        track: SymbolTrack,
        event: AudioCueEvent,
        nowMs: Long,
        cooldownMs: Long
    ): Boolean {
        val last = track.lastFiredByEvent[event] ?: return true
        return (nowMs - last) >= cooldownMs.coerceAtLeast(0L)
    }

    private fun format2(value: Double): String =
        String.format(java.util.Locale.US, "%.2f", value)
}
