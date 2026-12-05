package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class BodySeamScalpConfig(
    /**
     * Manual: anchors are mapped on the 5-minute or 30-minute chart and the sweep is executed on
     * the 1-minute. A single-timeframe detector therefore runs across the scalping band.
     */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M1,
        Timeframe.M3,
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30
    ),
    /** How far back the anchor pair may sit and still be a live seam. */
    val maxBarsSinceAnchor: Int = 30,
    /** Minimum bars between the anchor pair and the retest, so the seam is genuinely revisited. */
    val minBarsBeforeRetest: Int = 2,
    /** Each anchor candle must carry at least this body-to-range ratio to count as "solid". */
    val minAnchorBodyRatio: Double = 0.55,
    /** Stop buffer beyond the sweep wick, as a multiple of the recent average range. */
    val stopBufferAtrMultiple: Double = 0.18
)

/**
 * **2-Green Candle Body Liquidity Scalp** — manual §3.5 (and its bearish mirror).
 *
 * In aggressive trends institutional algorithms defend the *body close* of displacement candles
 * rather than waiting for deep wick pullbacks. The setup maps the horizontal liquidity seam resting
 * at the body boundary of two consecutive momentum candles and trades the sweep of that seam.
 *
 * Checklist, per the manual:
 *  1. **Anchor mapping** — locate an impulse run featuring two consecutive solid green candles and
 *     draw a horizontal line across the *Close boundary (top of the body) of the second candle*.
 *  2. **Retest monitoring** — as price pulls back to that line, look for a liquidity sweep rejection
 *     candle: a Hammer or a Hanging Man with an elongated lower wick.
 *  3. **Filtering rule** — "The retesting candle's body must not close below the marked horizontal
 *     line. Clean wick penetration with a body close above the line confirms institutional
 *     defense."
 *
 * Execution: enter on the close of the sweep rejection candle, stop tightly beneath the lowest point
 * of the rejection wick, and project the *vertical body height of the second anchor candle* from the
 * entry to set the take-profit.
 */
class BodySeamScalpDetector(
    private val config: BodySeamScalpConfig = BodySeamScalpConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.BODY_SEAM
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    /** A mapped body seam plus the anchor body height used for the measured move. */
    private data class Seam(
        val side: TradeSide,
        val anchorIndex: Int,
        val seamPrice: Double,
        val anchorBodyHeight: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.minBarsBeforeRetest + 4) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) return PatternDetectionResult()

        val seam = findSeam(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = seam.side == TradeSide.LONG

        // Sweep validation: wick through the seam, body closing back on the defending side.
        val bodyHigh = InstitutionalCandleFilters.bodyHigh(last)
        val bodyLow = InstitutionalCandleFilters.bodyLow(last)
        val sweptSeam = if (isLong) {
            last.low < seam.seamPrice && bodyLow >= seam.seamPrice
        } else {
            last.high > seam.seamPrice && bodyHigh <= seam.seamPrice
        }
        if (!sweptSeam) return PatternDetectionResult()

        val rejectionConfirmed = if (isLong) {
            InstitutionalCandleFilters.isHammer(last)
        } else {
            InstitutionalCandleFilters.isShootingStar(last)
        }
        if (!rejectionConfirmed) return PatternDetectionResult()

        val entry = last.close
        val buffer = avgRange * config.stopBufferAtrMultiple
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult()

        // Measured move: the anchor candle's own body height projected from the entry.
        val target1 = if (isLong) entry + seam.anchorBodyHeight else entry - seam.anchorBodyHeight
        val target2 = if (isLong) {
            entry + seam.anchorBodyHeight * 2.0
        } else {
            entry - seam.anchorBodyHeight * 2.0
        }
        if (isLong && target1 <= entry) return PatternDetectionResult()
        if (!isLong && target1 >= entry) return PatternDetectionResult()

        val ts = last.timestamp.toEpochMilli()
        val metrics = CandleQuality.analyze(last, avgRange)
        var confidence = 60
        if (metrics.grade == CandleGrade.REJECTION) confidence += 14
        confidence += ((seam.anchorBodyHeight / risk).coerceAtMost(3.0) * 5).toInt()

        val zone = PatternZone(
            id = "${PatternType.BODY_SEAM.name}_${context.symbol}_${context.timeframe.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.BODY_SEAM,
            side = seam.side,
            high = if (isLong) seam.seamPrice else last.high,
            low = if (isLong) last.low else seam.seamPrice,
            startTimeMillis = candles[seam.anchorIndex].timestamp.toEpochMilli(),
            endTimeMillis = ts,
            label = if (isLong) "2-candle body seam (demand)" else "2-candle body seam (supply)",
            colorHex = if (isLong) "#26A69A" else "#EF5350"
        )

        val signal = PatternSignal(
            id = "${PatternType.BODY_SEAM.name}_${context.symbol}_${context.timeframe.name}_" +
                "${seam.side.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.BODY_SEAM,
            side = seam.side,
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
                "Body seam ${fmt(seam.seamPrice)} mapped from the close of the second consecutive " +
                    "${if (isLong) "green" else "red"} momentum candle",
                "Liquidity sweep: wick penetrated the seam, body closed back " +
                    "${if (isLong) "above" else "below"} it — institutional defense confirmed",
                "Anchor body height ${fmt(seam.anchorBodyHeight)} projected from entry ${fmt(entry)} " +
                    "• T1 ${fmt(target1)} • SL behind the sweep wick ${fmt(stop)}"
            )
        )

        return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
    }

    /**
     * Finds the most recent two-candle momentum anchor whose body seam has not since been given up
     * by a body close on the wrong side.
     */
    private fun findSeam(candles: List<Candle>, avgRange: Double, lastIdx: Int): Seam? {
        val earliest = (lastIdx - config.maxBarsSinceAnchor).coerceAtLeast(1)
        val latest = lastIdx - config.minBarsBeforeRetest

        for (second in latest downTo earliest) {
            val first = second - 1
            if (first < 0) continue
            val c1 = candles[first]
            val c2 = candles[second]

            val bullish = InstitutionalCandleFilters.isBullish(c1) &&
                InstitutionalCandleFilters.isBullish(c2)
            val bearish = InstitutionalCandleFilters.isBearish(c1) &&
                InstitutionalCandleFilters.isBearish(c2)
            if (!bullish && !bearish) continue

            // "two consecutive, solid green candles" — both must be real bodies, neither neutral.
            val m1 = CandleQuality.analyze(c1, avgRange)
            val m2 = CandleQuality.analyze(c2, avgRange)
            if (m1.bodyRatio < config.minAnchorBodyRatio) continue
            if (m2.bodyRatio < config.minAnchorBodyRatio) continue
            if (InstitutionalCandleFilters.isNeutralMarubozu(c2, avgRange)) continue

            // Clean impulse: the second candle must extend the first one's body.
            if (bullish && c2.close <= c1.close) continue
            if (bearish && c2.close >= c1.close) continue

            val side = if (bullish) TradeSide.LONG else TradeSide.SHORT
            val seamPrice = c2.close
            val anchorBodyHeight = InstitutionalCandleFilters.body(c2)
            if (anchorBodyHeight <= 0.0) continue

            // The seam is dead once a body has closed through it on the wrong side.
            var surrendered = false
            for (i in (second + 1) until lastIdx) {
                val c = candles[i]
                if (side == TradeSide.LONG) {
                    if (InstitutionalCandleFilters.bodyHigh(c) < seamPrice) { surrendered = true; break }
                } else {
                    if (InstitutionalCandleFilters.bodyLow(c) > seamPrice) { surrendered = true; break }
                }
            }
            if (surrendered) continue

            // Price must actually have travelled away from the seam before returning to it.
            val travelled = (second + 1 until lastIdx).any { i ->
                if (side == TradeSide.LONG) candles[i].high > seamPrice else candles[i].low < seamPrice
            }
            if (!travelled) continue

            return Seam(
                side = side,
                anchorIndex = second,
                seamPrice = seamPrice,
                anchorBodyHeight = anchorBodyHeight
            )
        }
        return null
    }

    private fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)
}
