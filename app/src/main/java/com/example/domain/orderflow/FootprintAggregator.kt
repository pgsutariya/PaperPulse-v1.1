package com.example.domain.orderflow

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Pure-Kotlin Domain aggregator that converts executed [OrderflowTradeEvent]s (or OHLCV [Candle]s
 * when tick data is unavailable) into per-bar [FootprintBar] clusters.
 *
 * Honesty rules:
 * - When an incoming trade event has [AggressorSide.UNKNOWN], its volume is split evenly
 *   (`50%` bid / `50%` ask) and the resulting bar is flagged `isAggressorEstimated = true`.
 * - When falling back to OHLCV [Candle]s without exchange-reported aggressor data, volume is
 *   distributed across quantized bar price levels and split evenly (`50%` bid / `50%` ask)
 *   unless `candle.delta` was explicitly provided by a tick-capable feed; bars without exact
 *   exchange delta are always marked `isAggressorEstimated = true`.
 */
object FootprintAggregator {

    /**
     * Streams updated [FootprintBar] snapshots as [OrderflowTradeEvent]s arrive on [trades].
     *
     * Each emission returns the full chronologically ordered list of aggregated bars (capped to
     * [maxBars] most recent buckets) with running session-resetting CVD.
     */
    fun aggregateStream(
        trades: Flow<OrderflowTradeEvent>,
        timeframe: Timeframe,
        priceStep: BigDecimal,
        segment: MarketSegment? = null,
        maxBars: Int = 60
    ): Flow<List<FootprintBar>> = flow {
        val safeStep = sanitizePriceStep(priceStep)
        val buckets = linkedMapOf<Long, MutableBarAccumulator>()

        trades.collect { event ->
            if (event.volume < 0.0 || !event.volume.isFinite()) return@collect
            val bucketStart = SessionCalendar.bucketStart(timeframe, event.timestampMillis, segment)
            val acc = buckets.getOrPut(bucketStart) { MutableBarAccumulator(bucketStart) }
            acc.addTrade(
                quantizedPrice = quantizePrice(event.price, safeStep),
                volume = event.volume,
                side = event.aggressorSide
            )
            while (buckets.size > maxBars) {
                val oldestKey = buckets.keys.first()
                buckets.remove(oldestKey)
            }
            emit(finalizeBars(buckets.values.toList(), safeStep, segment))
        }
    }

    /**
     * Aggregates a batch of [OrderflowTradeEvent]s into chronologically ordered [FootprintBar]s.
     */
    fun aggregateTrades(
        trades: List<OrderflowTradeEvent>,
        timeframe: Timeframe,
        priceStep: BigDecimal,
        segment: MarketSegment? = null
    ): List<FootprintBar> {
        if (trades.isEmpty()) return emptyList()
        val safeStep = sanitizePriceStep(priceStep)
        val sorted = trades.sortedBy { it.timestampMillis }
        val buckets = linkedMapOf<Long, MutableBarAccumulator>()

        for (event in sorted) {
            if (event.volume < 0.0 || !event.volume.isFinite()) continue
            val bucketStart = SessionCalendar.bucketStart(timeframe, event.timestampMillis, segment)
            val acc = buckets.getOrPut(bucketStart) { MutableBarAccumulator(bucketStart) }
            acc.addTrade(
                quantizedPrice = quantizePrice(event.price, safeStep),
                volume = event.volume,
                side = event.aggressorSide
            )
        }
        return finalizeBars(buckets.values.toList(), safeStep, segment)
    }

    /**
     * Synthesizes aggregated [FootprintBar]s from OHLCV [Candle]s when a live trade stream is not
     * available (e.g., historical bars or LTP-only Indian/US/Forex feeds).
     *
     * When `candle.delta` is null (aggressor side unknown), volume at every price level is split
     * evenly (50% bid / 50% ask) and `isAggressorEstimated = true` is set so the UI always labels
     * the footprint honestly.
     */
    fun aggregateFromCandles(
        candles: List<Candle>,
        priceStep: BigDecimal,
        segment: MarketSegment? = null
    ): List<FootprintBar> {
        if (candles.isEmpty()) return emptyList()
        val safeStep = sanitizePriceStep(priceStep)
        val sorted = candles.sortedBy { it.timestamp.toEpochMilli() }
        val accumulators = ArrayList<MutableBarAccumulator>(sorted.size)

        for (candle in sorted) {
            val barStart = candle.timestamp.toEpochMilli()
            val acc = MutableBarAccumulator(barStart)
            val totalVol = candle.volume.coerceAtLeast(0.0)
            val lowQ = quantizePrice(BigDecimal.valueOf(candle.low), safeStep)
            val highQ = quantizePrice(BigDecimal.valueOf(candle.high), safeStep)

            val levels = buildPriceLevels(lowQ, highQ, safeStep, maxLevels = 10)
            val exactDelta = candle.delta
            val isEstimated = exactDelta == null

            val askFraction = if (exactDelta != null && totalVol > 0.0) {
                ((totalVol + exactDelta) / (2.0 * totalVol)).coerceIn(0.0, 1.0)
            } else {
                // Unknown aggressor: strictly split volume evenly (50/50).
                0.5
            }
            val bidFraction = 1.0 - askFraction

            // Distribute bar volume with gentle weighting near close/body while summing exactly to totalVol.
            val weights = levels.map { level ->
                val p = level.toDouble()
                val bodyLow = minOf(candle.open, candle.close)
                val bodyHigh = maxOf(candle.open, candle.close)
                if (p in bodyLow..bodyHigh) 1.5 else 1.0
            }
            val weightSum = weights.sum().coerceAtLeast(1.0)

            levels.forEachIndexed { idx, level ->
                val levelVol = totalVol * (weights[idx] / weightSum)
                val askVol = levelVol * askFraction
                val bidVol = levelVol * bidFraction
                acc.addPreSplit(level, bidVol, askVol, estimated = isEstimated)
            }
            accumulators += acc
        }

        return finalizeBars(accumulators, safeStep, segment)
    }

    /**
     * Suggests a clean human-readable price step for footprint clustering given a recent candle
     * window and optional instrument tick size.
     */
    fun suggestPriceStep(candles: List<Candle>, tickSize: BigDecimal? = null): BigDecimal {
        val minTick = tickSize?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("0.01")
        if (candles.isEmpty()) return minTick
        val recent = candles.takeLast(30)
        val avgRange = recent.map { max(0.0, it.high - it.low) }.average()
        if (!avgRange.isFinite() || avgRange <= 0.0) return minTick

        // Target ~5-7 price rows per typical candle bar.
        val rawStep = avgRange / 5.5
        val magnitude = 10.0.pow(floor(log10(rawStep.coerceAtLeast(1e-8))))
        val normalized = rawStep / magnitude
        val nice = when {
            normalized <= 1.2 -> 1.0
            normalized <= 2.5 -> 2.0
            normalized <= 5.5 -> 5.0
            else -> 10.0
        }
        val candidate = BigDecimal.valueOf(nice * magnitude).stripTrailingZeros()
        val chosen = if (candidate < minTick) minTick else candidate
        return sanitizePriceStep(chosen)
    }

    /**
     * Quantizes [price] down to the nearest multiple of [priceStep].
     */
    fun quantizePrice(price: BigDecimal, priceStep: BigDecimal): BigDecimal {
        val safeStep = sanitizePriceStep(priceStep)
        val units = price.divide(safeStep, 0, RoundingMode.FLOOR)
        return units.multiply(safeStep).setScale(safeStep.scale(), RoundingMode.HALF_UP)
    }

    private fun buildPriceLevels(
        low: BigDecimal,
        high: BigDecimal,
        step: BigDecimal,
        maxLevels: Int
    ): List<BigDecimal> {
        if (high <= low) return listOf(low)
        val rawCount = high.subtract(low)
            .divide(step, 0, RoundingMode.CEILING)
            .toInt()
            .coerceAtLeast(1) + 1
        val effectiveStep = if (rawCount > maxLevels) {
            val factor = BigDecimal.valueOf(((rawCount - 1) / maxLevels + 1).toLong())
            step.multiply(factor)
        } else {
            step
        }
        val levels = mutableListOf<BigDecimal>()
        var cur = low
        var guard = 0
        while (cur <= high && guard < maxLevels + 2) {
            levels += cur.setScale(step.scale(), RoundingMode.HALF_UP)
            cur = cur.add(effectiveStep)
            guard++
        }
        if (levels.isEmpty()) levels += low
        return levels
    }

    private fun finalizeBars(
        accumulators: List<MutableBarAccumulator>,
        priceStep: BigDecimal,
        segment: MarketSegment?
    ): List<FootprintBar> {
        val sorted = accumulators.sortedBy { it.barStartMillis }
        val result = ArrayList<FootprintBar>(sorted.size)
        var runningCvd = 0.0
        var lastSessionDay: Long? = null

        for (acc in sorted) {
            val sessionDay = SessionCalendar.sessionDayKey(acc.barStartMillis, segment)
            if (lastSessionDay != null && sessionDay != lastSessionDay) {
                runningCvd = 0.0
            }
            lastSessionDay = sessionDay

            val totalBid = acc.bidByPrice.values.sum()
            val totalAsk = acc.askByPrice.values.sum()
            val delta = totalAsk - totalBid
            runningCvd += delta

            val allLevels = acc.bidByPrice.keys + acc.askByPrice.keys
            val pocPrice = allLevels.maxByOrNull { level ->
                (acc.bidByPrice[level] ?: 0.0) + (acc.askByPrice[level] ?: 0.0)
            }

            result += FootprintBar(
                barStartMillis = acc.barStartMillis,
                priceStep = priceStep,
                bidVolumeByPrice = acc.bidByPrice.toMap(),
                askVolumeByPrice = acc.askByPrice.toMap(),
                totalBidVolume = totalBid,
                totalAskVolume = totalAsk,
                delta = delta,
                cumulativeDelta = runningCvd,
                pocPrice = pocPrice,
                isAggressorEstimated = acc.hasEstimatedVolume
            )
        }
        return result
    }

    private fun sanitizePriceStep(step: BigDecimal): BigDecimal {
        val positive = if (step <= BigDecimal.ZERO) BigDecimal("0.01") else step
        val stripped = positive.stripTrailingZeros()
        val scale = max(0, stripped.scale()).coerceAtMost(8)
        return stripped.setScale(scale, RoundingMode.HALF_UP)
    }

    private class MutableBarAccumulator(val barStartMillis: Long) {
        val bidByPrice = linkedMapOf<BigDecimal, Double>()
        val askByPrice = linkedMapOf<BigDecimal, Double>()
        var hasEstimatedVolume: Boolean = false

        fun addTrade(quantizedPrice: BigDecimal, volume: Double, side: AggressorSide) {
            when (side) {
                AggressorSide.BUY -> {
                    askByPrice[quantizedPrice] = (askByPrice[quantizedPrice] ?: 0.0) + volume
                }
                AggressorSide.SELL -> {
                    bidByPrice[quantizedPrice] = (bidByPrice[quantizedPrice] ?: 0.0) + volume
                }
                AggressorSide.UNKNOWN -> {
                    val half = volume * 0.5
                    bidByPrice[quantizedPrice] = (bidByPrice[quantizedPrice] ?: 0.0) + half
                    askByPrice[quantizedPrice] = (askByPrice[quantizedPrice] ?: 0.0) + half
                    hasEstimatedVolume = true
                }
            }
        }

        fun addPreSplit(
            quantizedPrice: BigDecimal,
            bidVolume: Double,
            askVolume: Double,
            estimated: Boolean
        ) {
            if (bidVolume > 0.0 || abs(bidVolume) == 0.0) {
                bidByPrice[quantizedPrice] = (bidByPrice[quantizedPrice] ?: 0.0) + bidVolume
            }
            if (askVolume > 0.0 || abs(askVolume) == 0.0) {
                askByPrice[quantizedPrice] = (askByPrice[quantizedPrice] ?: 0.0) + askVolume
            }
            if (estimated) hasEstimatedVolume = true
        }
    }
}
