package com.example.domain.pattern

import com.example.domain.analysis.SessionCalendar
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class PdhPdlSweepConfig(
    /** Manual: "Shift to the 5-minute timeframe as price approaches either daily level." */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M3,
        Timeframe.M5,
        Timeframe.M15
    ),
    /** Stop buffer beyond the sweep wick tip, as a multiple of the recent average range. */
    val stopBufferAtrMultiple: Double = 0.15,
    /** The sweep wick must clear the level by at least this multiple of the average range. */
    val minPokeAtrMultiple: Double = 0.02,
    /** Reject setups whose measured median target is closer than this multiple of the risk. */
    val minRewardMultiple: Double = 0.8
)

/**
 * **Previous Day High / Low (PDH / PDL) Sweep — Turtle Soup Model** — manual §4.3.
 *
 * Daily extremes hold the market's most concentrated pools of resting retail stop orders: the PDH
 * holds buy-stop liquidity and the PDL holds sell-stop liquidity. The model trades the institutional
 * stop run — price pokes beyond the boundary to absorb those orders, fails to gain acceptance, and
 * reverses back toward daily equilibrium.
 *
 * Sweep validation, per the manual's "Crucial Rule of Non-Acceptance":
 *  - price must poke beyond the PDH or PDL;
 *  - the interacting candle must print a long rejection wick (Shooting Star at PDH, Inverted
 *    Hammer / Hammer at PDL);
 *  - **the body must close back inside the prior day's range**. "If a candle body closes cleanly
 *    outside the level, a true daily breakout is underway; abort the sweep setup immediately" —
 *    enforced for the whole current session, not just the trigger bar.
 *
 * Targeting: the primary take-profit is the **50% equilibrium (median) of the prior day's range**.
 * The manual makes booking there mandatory ("Take 100% profit or a minimum of 80% partial profit at
 * this 50% median line"), so `target1` is the median and `target2` only carries the opposite
 * prior-day extreme for context.
 */
class PdhPdlSweepDetector(
    private val config: PdhPdlSweepConfig = PdhPdlSweepConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.PDH_PDL_SWEEP
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    /** Prior-session extremes and the equilibrium derived from them. */
    private data class PriorDayRange(
        val high: Double,
        val low: Double,
        val currentDayStartIndex: Int
    ) {
        val median: Double get() = (high + low) / 2.0
        val height: Double get() = high - low
    }

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 10) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val prior = resolvePriorDayRange(candles, context) ?: return PatternDetectionResult()
        if (prior.height <= 0.0) return PatternDetectionResult()

        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)
        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) return PatternDetectionResult()

        val minPoke = avgRange * config.minPokeAtrMultiple
        val bodyHigh = InstitutionalCandleFilters.bodyHigh(last)
        val bodyLow = InstitutionalCandleFilters.bodyLow(last)

        // Abort entirely once the current session has accepted outside a level: that is a genuine
        // daily breakout, not a sweep.
        val acceptedAbove = hasBodyAcceptanceOutside(candles, prior, above = true)
        val acceptedBelow = hasBodyAcceptanceOutside(candles, prior, above = false)

        val sweptHigh = !acceptedAbove &&
            last.high > prior.high + minPoke &&
            bodyHigh < prior.high &&
            InstitutionalCandleFilters.isShootingStar(last)

        val sweptLow = !acceptedBelow &&
            last.low < prior.low - minPoke &&
            bodyLow > prior.low &&
            InstitutionalCandleFilters.isHammer(last)

        if (!sweptHigh && !sweptLow) return PatternDetectionResult()

        val isLong = sweptLow
        val side = if (isLong) TradeSide.LONG else TradeSide.SHORT
        val entry = last.close
        val buffer = avgRange * config.stopBufferAtrMultiple
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult()

        val target1 = prior.median
        val target2 = if (isLong) prior.high else prior.low

        // The median must still be a worthwhile distance in the trade's direction.
        if (isLong && target1 <= entry) return PatternDetectionResult()
        if (!isLong && target1 >= entry) return PatternDetectionResult()
        if (abs(target1 - entry) < risk * config.minRewardMultiple) return PatternDetectionResult()

        val ts = last.timestamp.toEpochMilli()
        val levelName = if (isLong) "PDL" else "PDH"
        val level = if (isLong) prior.low else prior.high
        val metrics = CandleQuality.analyze(last, avgRange)
        var confidence = 68
        confidence += if (metrics.grade == CandleGrade.REJECTION) 14 else 0
        confidence += ((abs(target1 - entry) / risk).coerceAtMost(3.0) * 4).toInt()

        val zone = PatternZone(
            id = "${PatternType.PDH_PDL_SWEEP.name}_${context.symbol}_${context.timeframe.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.PDH_PDL_SWEEP,
            side = side,
            high = if (isLong) prior.low else last.high,
            low = if (isLong) last.low else prior.high,
            startTimeMillis = ts,
            endTimeMillis = ts,
            label = "$levelName sweep (Turtle Soup)",
            colorHex = if (isLong) "#26A69A" else "#EF5350"
        )

        val signal = PatternSignal(
            id = "${PatternType.PDH_PDL_SWEEP.name}_${context.symbol}_${context.timeframe.name}_" +
                "${side.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.PDH_PDL_SWEEP,
            side = side,
            barIndex = lastIdx,
            signalTimestampMillis = ts,
            entryPrice = entry,
            stopLoss = stop,
            target1 = target1,
            target2 = target2,
            riskDistance = risk,
            riskPercent = if (entry != 0.0) risk / abs(entry) * 100.0 else 0.0,
            confidenceScore = confidence.coerceIn(0, 100),
            isSecondEntry = false,
            zone = zone,
            reasons = listOf(
                "$levelName ${fmt(level)} swept: wick cleared the level and the body closed back " +
                    "inside the prior day's range",
                "${if (isLong) "Hammer" else "Shooting Star"} non-acceptance print • entry on the " +
                    "rejection close ${fmt(entry)} • SL beyond the wick tip ${fmt(stop)}",
                "Prior day range ${fmt(prior.low)}–${fmt(prior.high)} • book 80–100% at the 50% " +
                    "equilibrium ${fmt(target1)} (order flow routinely stalls there)"
            )
        )

        return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
    }

    /**
     * Resolves the extremes of the most recent *completed* session together with the index at which
     * the current session begins. Day boundaries come from [SessionCalendar.sessionDayKey], so NSE /
     * MCX use IST, crypto UTC, and US / FX New York.
     */
    private fun resolvePriorDayRange(
        candles: List<Candle>,
        context: PatternDetectionContext
    ): PriorDayRange? {
        val keys = candles.map {
            SessionCalendar.sessionDayKey(it.timestamp.toEpochMilli(), context.segment)
        }
        val currentKey = keys.lastOrNull() ?: return null

        var currentStart = candles.size
        for (i in candles.indices.reversed()) {
            if (keys[i] != currentKey) break
            currentStart = i
        }
        if (currentStart <= 0) return null

        val priorKey = keys[currentStart - 1]
        var priorStart = currentStart
        for (i in (currentStart - 1) downTo 0) {
            if (keys[i] != priorKey) break
            priorStart = i
        }

        val priorCandles = candles.subList(priorStart, currentStart)
        if (priorCandles.isEmpty()) return null

        return PriorDayRange(
            high = priorCandles.maxOf { it.high },
            low = priorCandles.minOf { it.low },
            currentDayStartIndex = currentStart
        )
    }

    /**
     * True when any candle in the current session has already closed its body cleanly outside the
     * level — the manual's abort condition for a true daily breakout.
     */
    private fun hasBodyAcceptanceOutside(
        candles: List<Candle>,
        prior: PriorDayRange,
        above: Boolean
    ): Boolean {
        for (i in prior.currentDayStartIndex..candles.lastIndex - 1) {
            val c = candles[i]
            if (above) {
                if (InstitutionalCandleFilters.bodyLow(c) > prior.high) return true
            } else {
                if (InstitutionalCandleFilters.bodyHigh(c) < prior.low) return true
            }
        }
        return false
    }

    private fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)
}
