package com.example.domain.orderflow

import com.example.domain.signal.Candle
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin calculator for OHLCV-based **Volume Profile** and **Market Profile (TPO)**
 * histograms across any visible range of candles.
 *
 * Requires only OHLCV data, so both profiles are available on ALL market segments and feeds.
 */
object ProfileCalculator {

    private const val THIRTY_MINUTES_MS = 30L * 60L * 1_000L

    /**
     * Standard Market Profile TPO bracket letters (`A`..`Z`, then `a`..`z` for 24h markets).
     */
    private const val TPO_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    /**
     * Computes a horizontal Volume Profile histogram across [candles], including Point of Control
     * (POC) and the symmetric [valueAreaFraction] (default 70%) Value Area (VAH / VAL).
     */
    fun computeVolumeProfile(
        candles: List<Candle>,
        binCount: Int = 24,
        valueAreaFraction: Double = 0.70,
        priceScale: Int = 2
    ): VolumeProfileResult {
        if (candles.isEmpty()) return VolumeProfileResult.EMPTY
        val safeBins = binCount.coerceIn(6, 64)
        val minLow = candles.minOf { it.low }
        val maxHigh = candles.maxOf { it.high }
        val span = maxHigh - minLow

        if (span <= 1e-9) {
            val totalVol = candles.sumOf { it.volume.coerceAtLeast(0.0) }
            val p = BigDecimal.valueOf(minLow).setScale(priceScale, RoundingMode.HALF_UP)
            return VolumeProfileResult(
                bins = listOf(VolumeProfileBin(p, totalVol, isPoc = true, inValueArea = true)),
                pocPrice = p,
                valueAreaHigh = p,
                valueAreaLow = p,
                totalVolume = totalVol
            )
        }

        val binHeight = span / safeBins
        val volumes = DoubleArray(safeBins)

        for (candle in candles) {
            val vol = candle.volume.coerceAtLeast(0.0)
            if (vol <= 0.0) continue
            val lowIdx = ((candle.low - minLow) / binHeight).toInt().coerceIn(0, safeBins - 1)
            val highIdx = ((candle.high - minLow) / binHeight).toInt().coerceIn(lowIdx, safeBins - 1)
            val touched = (highIdx - lowIdx + 1).coerceAtLeast(1)
            val share = vol / touched
            for (idx in lowIdx..highIdx) {
                volumes[idx] += share
            }
        }

        val totalVolume = volumes.sum()
        if (totalVolume <= 0.0) return VolumeProfileResult.EMPTY

        val pocIdx = volumes.indices.maxByOrNull { volumes[it] } ?: 0
        val valueAreaIndices = expandValueArea(volumes, pocIdx, totalVolume * valueAreaFraction.coerceIn(0.5, 0.95))

        val binsDesc = (safeBins - 1 downTo 0).map { idx ->
            val midPrice = minLow + (idx + 0.5) * binHeight
            VolumeProfileBin(
                priceLevel = BigDecimal.valueOf(midPrice).setScale(priceScale, RoundingMode.HALF_UP),
                volume = volumes[idx],
                isPoc = idx == pocIdx,
                inValueArea = idx in valueAreaIndices
            )
        }

        val pocPrice = BigDecimal.valueOf(minLow + (pocIdx + 0.5) * binHeight)
            .setScale(priceScale, RoundingMode.HALF_UP)
        val vahIdx = valueAreaIndices.maxOrNull() ?: pocIdx
        val valIdx = valueAreaIndices.minOrNull() ?: pocIdx
        val vah = BigDecimal.valueOf(minLow + (vahIdx + 1.0) * binHeight)
            .setScale(priceScale, RoundingMode.HALF_UP)
        val valPrice = BigDecimal.valueOf(minLow + valIdx * binHeight)
            .setScale(priceScale, RoundingMode.HALF_UP)

        return VolumeProfileResult(
            bins = binsDesc,
            pocPrice = pocPrice,
            valueAreaHigh = vah,
            valueAreaLow = valPrice,
            totalVolume = totalVolume
        )
    }

    /**
     * Computes a Market Profile (TPO) histogram from OHLCV [candles] by grouping bars into
     * 30-minute time brackets (`A`, `B`, `C`, ...) and printing each bracket's letter on every
     * price row visited during that 30-minute period.
     */
    fun computeMarketProfileTpo(
        candles: List<Candle>,
        rowCount: Int = 20,
        valueAreaFraction: Double = 0.70,
        priceScale: Int = 2
    ): MarketProfileResult {
        if (candles.isEmpty()) return MarketProfileResult.EMPTY
        val sorted = candles.sortedBy { it.timestamp.toEpochMilli() }
        val safeRows = rowCount.coerceIn(6, 48)
        val minLow = sorted.minOf { it.low }
        val maxHigh = sorted.maxOf { it.high }
        val span = maxHigh - minLow

        // Group candles into chronological 30-minute brackets (keep up to TPO_ALPHABET.length most recent).
        val groupedByBracket = linkedMapOf<Long, Pair<Double, Double>>()
        for (candle in sorted) {
            val bracketKey = Math.floorDiv(candle.timestamp.toEpochMilli(), THIRTY_MINUTES_MS)
            val existing = groupedByBracket[bracketKey]
            groupedByBracket[bracketKey] = if (existing == null) {
                candle.low to candle.high
            } else {
                min(existing.first, candle.low) to max(existing.second, candle.high)
            }
        }

        val brackets = groupedByBracket.entries
            .sortedBy { it.key }
            .takeLast(TPO_ALPHABET.length)

        if (brackets.isEmpty()) return MarketProfileResult.EMPTY

        if (span <= 1e-9) {
            val letters = (brackets.indices).map { TPO_ALPHABET[it] }.joinToString("")
            val p = BigDecimal.valueOf(minLow).setScale(priceScale, RoundingMode.HALF_UP)
            return MarketProfileResult(
                rows = listOf(TpoRow(p, letters, letters.length, isPoc = true, inValueArea = true)),
                pocPrice = p,
                valueAreaHigh = p,
                valueAreaLow = p,
                bracketCount = brackets.size
            )
        }

        val rowHeight = span / safeRows
        val builders = Array(safeRows) { StringBuilder() }

        brackets.forEachIndexed { bracketIdx, entry ->
            val letter = TPO_ALPHABET[bracketIdx]
            val (bLow, bHigh) = entry.value
            val lowIdx = ((bLow - minLow) / rowHeight).toInt().coerceIn(0, safeRows - 1)
            val highIdx = ((bHigh - minLow) / rowHeight).toInt().coerceIn(lowIdx, safeRows - 1)
            for (idx in lowIdx..highIdx) {
                builders[idx].append(letter)
            }
        }

        val counts = DoubleArray(safeRows) { builders[it].length.toDouble() }
        val totalTpos = counts.sum()
        if (totalTpos <= 0.0) return MarketProfileResult.EMPTY

        // Prefer row closest to center on ties (standard TPO POC tie-break).
        val midRow = (safeRows - 1) / 2.0
        val pocIdx = counts.indices.maxWithOrNull(
            compareBy<Int> { counts[it] }.thenByDescending { -kotlin.math.abs(it - midRow) }
        ) ?: 0

        val vaIndices = expandValueArea(counts, pocIdx, totalTpos * valueAreaFraction.coerceIn(0.5, 0.95))

        val rowsDesc = (safeRows - 1 downTo 0).map { idx ->
            val midPrice = minLow + (idx + 0.5) * rowHeight
            val letters = builders[idx].toString()
            TpoRow(
                priceLevel = BigDecimal.valueOf(midPrice).setScale(priceScale, RoundingMode.HALF_UP),
                letters = letters,
                count = letters.length,
                isPoc = idx == pocIdx,
                inValueArea = idx in vaIndices
            )
        }

        val pocPrice = BigDecimal.valueOf(minLow + (pocIdx + 0.5) * rowHeight)
            .setScale(priceScale, RoundingMode.HALF_UP)
        val vahIdx = vaIndices.maxOrNull() ?: pocIdx
        val valIdx = vaIndices.minOrNull() ?: pocIdx
        val vah = BigDecimal.valueOf(minLow + (vahIdx + 1.0) * rowHeight)
            .setScale(priceScale, RoundingMode.HALF_UP)
        val valPrice = BigDecimal.valueOf(minLow + valIdx * rowHeight)
            .setScale(priceScale, RoundingMode.HALF_UP)

        return MarketProfileResult(
            rows = rowsDesc,
            pocPrice = pocPrice,
            valueAreaHigh = vah,
            valueAreaLow = valPrice,
            bracketCount = brackets.size
        )
    }

    /**
     * Standard Market/Volume Profile value-area expansion starting at [pocIdx] and iteratively
     * adding the higher-weight neighbor (above or below) until [targetWeight] is reached.
     */
    private fun expandValueArea(
        weights: DoubleArray,
        pocIdx: Int,
        targetWeight: Double
    ): Set<Int> {
        val selected = linkedSetOf(pocIdx)
        var acc = weights[pocIdx]
        var low = pocIdx - 1
        var high = pocIdx + 1

        while (acc < targetWeight && (low >= 0 || high < weights.size)) {
            val lowWeight = if (low >= 0) weights[low] else -1.0
            val highWeight = if (high < weights.size) weights[high] else -1.0
            if (highWeight >= lowWeight) {
                if (high < weights.size) {
                    selected += high
                    acc += weights[high]
                    high++
                }
            } else {
                if (low >= 0) {
                    selected += low
                    acc += weights[low]
                    low--
                }
            }
        }
        return selected
    }
}
