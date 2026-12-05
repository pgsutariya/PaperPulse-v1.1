package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class QflFlotationConfig(
    /** Manual: "On the 15-minute chart, locate the primary baseline consolidation zone". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1
    ),
    /** Bars forming the baseline consolidation channel. */
    val baselineBars: Int = 10,
    /** The baseline must genuinely be a consolidation: height under this multiple of the average range. */
    val maxBaselineHeightAtrMultiple: Double = 2.20,
    /** And not a flatline either, or the bands become meaningless. */
    val minBaselineHeightAtrMultiple: Double = 0.40,
    /** Manual: flotation bands at 1.5x and 2.0x the channel width. */
    val firstBandMultiple: Double = 1.5,
    val secondBandMultiple: Double = 2.0,
    val bandAtrTolerance: Double = 0.35,
    val stopBufferAtrMultiple: Double = 0.18,
    val maxBarsSinceBaseline: Int = 40
)

/**
 * **QFL (Quantity Following Line) & Flotation of Money** — manual §6.5.
 *
 * The QFL framework discards oscillators for direct geometric flotation measurement: how far price
 * has displaced relative to the baseline institutional quantity band. Mathematical exhaustion sits
 * at the 1.5x and 2.0x bands.
 *
 * Construction:
 *  1. locate the primary baseline consolidation zone prior to trend expansion and draw the dual
 *     parallel lines enclosing it — the base QFL channel;
 *  2. project parallel bands at **1.5x and 2.0x the vertical width** of that channel;
 *  3. track price as it accelerates into those flotation zones.
 *
 * Entry is counter-trend on the closing print of an **Evening Star** (shorts at the upper bands) or
 * **Morning Star** (longs at the lower bands) touching the 1.5x or 2.0x line, with the stop behind
 * the reversal pattern's extreme wick and the take-profit a full mean reversion to the channel
 * median — the manual's quoted 1:3 to 1:5.
 */
class QflFlotationDetector(
    private val config: QflFlotationConfig = QflFlotationConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.QFL
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class Channel(
        val high: Double,
        val low: Double,
        val startIndex: Int,
        val endIndex: Int
    ) {
        val width: Double get() = high - low
        val median: Double get() = (high + low) / 2.0
    }

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.baselineBars + 6) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val channel = findBaseline(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val width = channel.width
        if (width <= 0.0) return PatternDetectionResult()

        val upper15 = channel.median + width * config.firstBandMultiple
        val upper20 = channel.median + width * config.secondBandMultiple
        val lower15 = channel.median - width * config.firstBandMultiple
        val lower20 = channel.median - width * config.secondBandMultiple

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.QFL,
            side = TradeSide.LONG,
            high = channel.high,
            low = channel.low,
            startTimeMillis = candles[channel.startIndex].timestamp.toEpochMilli(),
            endTimeMillis = candles[channel.endIndex].timestamp.toEpochMilli(),
            label = "QFL baseline channel (median ${ManualSetupSupport.fmt(channel.median)})"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        val tolerance = avgRange * config.bandAtrTolerance
        val first = candles.getOrNull(lastIdx - 2)
        val middle = candles.getOrNull(lastIdx - 1)
        if (first == null || middle == null) return PatternDetectionResult(zones = listOf(zone))

        // Upper flotation: Evening Star exhaustion -> short back to the median.
        val touchedUpper = (abs(last.high - upper15) <= tolerance || last.high >= upper15) &&
            last.high <= upper20 + tolerance * 4
        if (touchedUpper && InstitutionalCandleFilters.isEveningStar(first, middle, last)) {
            val band = if (last.high >= upper20 - tolerance) upper20 else upper15
            val entry = last.close
            val stop = last.high + avgRange * config.stopBufferAtrMultiple
            val signal = buildSignal(
                context, candles, lastIdx, TradeSide.SHORT, entry, stop,
                target1 = channel.median, channel = channel, band = band,
                bandLabel = if (band == upper20) "2.0x" else "1.5x", avgRange = avgRange, zone = zone
            )
            if (signal != null) return PatternDetectionResult(listOf(signal), listOf(zone))
        }

        // Lower flotation: Morning Star exhaustion -> long back to the median.
        val touchedLower = (abs(last.low - lower15) <= tolerance || last.low <= lower15) &&
            last.low >= lower20 - tolerance * 4
        if (touchedLower && InstitutionalCandleFilters.isMorningStar(first, middle, last)) {
            val band = if (last.low <= lower20 + tolerance) lower20 else lower15
            val entry = last.close
            val stop = last.low - avgRange * config.stopBufferAtrMultiple
            val signal = buildSignal(
                context, candles, lastIdx, TradeSide.LONG, entry, stop,
                target1 = channel.median, channel = channel, band = band,
                bandLabel = if (band == lower20) "2.0x" else "1.5x", avgRange = avgRange, zone = zone
            )
            if (signal != null) return PatternDetectionResult(listOf(signal), listOf(zone))
        }

        return PatternDetectionResult(zones = listOf(zone))
    }

    private fun buildSignal(
        context: PatternDetectionContext,
        candles: List<Candle>,
        lastIdx: Int,
        side: TradeSide,
        entry: Double,
        stop: Double,
        target1: Double,
        channel: Channel,
        band: Double,
        bandLabel: String,
        avgRange: Double,
        zone: PatternZone
    ): PatternSignal? {
        val last = candles[lastIdx]
        val isLong = side == TradeSide.LONG
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null
        val target2 = if (isLong) channel.high else channel.low
        val metrics = CandleQuality.analyze(last, avgRange)
        return ManualSetupSupport.signal(
            context = context,
            type = PatternType.QFL,
            side = side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(59, metrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "Price floated to the $bandLabel QFL band ${ManualSetupSupport.fmt(band)}, measured " +
                    "from the ${ManualSetupSupport.fmt(channel.width)}-wide baseline channel",
                "${if (isLong) "Morning Star" else "Evening Star"} exhaustion printed on the band — " +
                    "the manual's counter-trend trigger",
                "Entry ${ManualSetupSupport.fmt(entry)} • SL behind the reversal wick " +
                    "${ManualSetupSupport.fmt(stop)} • TP = full mean reversion to the channel median " +
                    "${ManualSetupSupport.fmt(target1)}"
            )
        )
    }

    /** Finds the most recent qualifying baseline consolidation prior to the current expansion. */
    private fun findBaseline(candles: List<Candle>, avgRange: Double, lastIdx: Int): Channel? {
        val maxHeight = avgRange * config.maxBaselineHeightAtrMultiple
        val minHeight = avgRange * config.minBaselineHeightAtrMultiple
        val earliest = (lastIdx - config.maxBarsSinceBaseline).coerceAtLeast(0)

        for (end in (lastIdx - 3) downTo (earliest + config.baselineBars - 1)) {
            val start = end - config.baselineBars + 1
            if (start < 0) break
            val window = candles.subList(start, end + 1)
            val high = window.maxOf { it.high }
            val low = window.minOf { it.low }
            val height = high - low
            if (height > maxHeight || height < minHeight) continue
            return Channel(high = high, low = low, startIndex = start, endIndex = end)
        }
        return null
    }
}
