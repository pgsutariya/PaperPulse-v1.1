package com.example.domain.orderflow

import com.example.domain.signal.Candle
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure-Kotlin detector for **Power Trades** bars — institutional expansion bars where BOTH:
 * 1. `bar.volume > volumeMultiplier * SMA(previous [volumeLookback] bars' volume)` (default `3.0x` over 20 bars), AND
 * 2. `(bar.high - bar.low) > atrMultiplier * ATR([atrPeriod])` (default `2.0x` over 14 bars).
 *
 * Uses strictly prior bars for the 20-bar average volume and ATR baseline so the spike bar itself
 * does not dilute its own detection threshold.
 */
object PowerTradesDetector {

    fun detect(
        candles: List<Candle>,
        volumeLookback: Int = 20,
        volumeMultiplier: Double = 3.0,
        atrPeriod: Int = 14,
        atrMultiplier: Double = 2.0,
        priceScale: Int = 2
    ): List<PowerTradeBar> {
        val requiredHistory = max(volumeLookback, atrPeriod)
        if (candles.size <= requiredHistory) return emptyList()

        // Compute True Range series for every bar.
        val trueRanges = DoubleArray(candles.size)
        for (i in candles.indices) {
            val c = candles[i]
            val hl = max(0.0, c.high - c.low)
            trueRanges[i] = if (i == 0) {
                hl
            } else {
                val prevClose = candles[i - 1].close
                max(hl, max(abs(c.high - prevClose), abs(c.low - prevClose)))
            }
        }

        // Wilder-smoothed ATR series; atr[i] is ATR through index i.
        val atr = DoubleArray(candles.size)
        var initialSum = 0.0
        for (i in 0 until atrPeriod) {
            initialSum += trueRanges[i]
        }
        atr[atrPeriod - 1] = initialSum / atrPeriod
        for (i in atrPeriod until candles.size) {
            atr[i] = ((atr[i - 1] * (atrPeriod - 1)) + trueRanges[i]) / atrPeriod
        }

        val detected = mutableListOf<PowerTradeBar>()
        for (i in requiredHistory until candles.size) {
            val bar = candles[i]
            var volSum = 0.0
            for (j in (i - volumeLookback) until i) {
                volSum += candles[j].volume.coerceAtLeast(0.0)
            }
            val avgVol20 = volSum / volumeLookback
            val baselineAtr = atr[i - 1]
            val barRange = max(0.0, bar.high - bar.low)

            if (avgVol20 <= 0.0 || baselineAtr <= 1e-9) continue

            val volMultiple = bar.volume / avgVol20
            val rangeMultiple = barRange / baselineAtr

            if (volMultiple > volumeMultiplier && rangeMultiple > atrMultiplier) {
                detected += PowerTradeBar(
                    barIndex = i,
                    barStartMillis = bar.timestamp.toEpochMilli(),
                    closePrice = BigDecimal.valueOf(bar.close).setScale(priceScale, RoundingMode.HALF_UP),
                    volume = bar.volume,
                    avgVolume20 = avgVol20,
                    volumeMultiple = volMultiple,
                    barRange = barRange,
                    atr14 = baselineAtr,
                    rangeAtrMultiple = rangeMultiple,
                    isBullish = bar.close >= bar.open
                )
            }
        }

        return detected
    }
}
