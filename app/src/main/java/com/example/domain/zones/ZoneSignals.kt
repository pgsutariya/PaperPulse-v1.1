package com.example.domain.zones

import com.example.domain.analysis.CandleResampler
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

/** A zone whose proximal line the last closed candle's body has just reached. */
data class ZoneRetestHit(
    val zone: SupplyDemandZone,
    /** Tests before this one: 0 means this is the zone's first retest. */
    val priorTests: Int,
    /** The zone's score as it stood before this retest. */
    val scoreBefore: Double
)

/**
 * Shared by the D/S Zone retest signal, the MTFA setup signal and the zone-entry alert, so all
 * three agree on what "price is at a zone" means: the zone rules count a test when a candle body
 * reaches the proximal line, and a retest is the newest candle being that test.
 */
object ZoneSignals {

    /**
     * Zones the last candle of [candles] has just retested, best first. Zones already tested more
     * than [maxPriorTests] times before this candle are left out, and so is any zone the candle
     * broke (detection drops broken zones).
     */
    fun latestRetests(candles: List<Candle>, maxPriorTests: Int = 1): List<ZoneRetestHit> {
        if (candles.size < 10) return emptyList()
        val last = candles.lastIndex
        return SupplyDemandZones.detect(candles, maxTests = maxPriorTests + 1)
            .filter { it.lastTestIndex == last }
            .map { z ->
                val prior = (z.tests - 1).coerceAtLeast(0)
                ZoneRetestHit(z, prior, SupplyDemandZones.freshnessPoints(prior) + z.score.legOut + z.score.base)
            }
            .sortedWith(compareByDescending<ZoneRetestHit> { it.scoreBefore }.thenByDescending { it.zone.startTimeMillis })
    }

    /**
     * The three timeframes [preset] reads, taken from the candles the app already keeps.
     * 75-minute bars are built from 15-minute history and monthly or quarterly bars from daily
     * history, so no extra history has to be fetched. Returns null unless every frame rests on
     * real exchange history ([isReal]); analysis on placeholder candles would look real and
     * mean nothing.
     */
    fun mtfaFrames(
        preset: MtfaPreset,
        candlesByTimeframe: Map<Timeframe, List<Candle>>,
        segment: MarketSegment?,
        isReal: (Timeframe) -> Boolean
    ): Triple<List<Candle>, List<Candle>, List<Candle>>? {
        val frames = preset.frames.map { frame(it, candlesByTimeframe, segment, isReal) ?: return null }
        return Triple(frames[0], frames[1], frames[2])
    }

    private fun frame(
        tf: Timeframe,
        byTf: Map<Timeframe, List<Candle>>,
        segment: MarketSegment?,
        isReal: (Timeframe) -> Boolean
    ): List<Candle>? {
        fun direct(t: Timeframe) = byTf[t]?.takeIf { isReal(t) && it.size >= MIN_BARS }
        // A bar built from finer history is used only once complete, so a "last closed bar"
        // never turns out to be half a bar.
        fun from(source: Timeframe) = byTf[source]?.takeIf { isReal(source) && it.isNotEmpty() }
            ?.let { list -> CandleResampler.resampleWithSpans(list, tf, segment, source).filter { it.isComplete }.map { it.candle } }
        return when (tf) {
            Timeframe.M75 -> direct(tf) ?: from(Timeframe.M15)
            Timeframe.M125 -> direct(tf) ?: from(Timeframe.M5)
            Timeframe.W1 -> direct(tf) ?: from(Timeframe.D1)
            Timeframe.MN1, Timeframe.Q1 -> direct(tf) ?: from(Timeframe.D1)
            else -> byTf[tf]?.takeIf { isReal(tf) }
        }
    }

    private const val MIN_BARS = 30
}
