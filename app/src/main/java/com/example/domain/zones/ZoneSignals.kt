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
        return latestRetestsFromZones(
            zones = SupplyDemandZones.detect(candles, maxTests = maxPriorTests + 1),
            lastIndex = candles.lastIndex,
            maxPriorTests = maxPriorTests
        )
    }

    internal fun latestRetestsFromZones(
        zones: List<SupplyDemandZone>,
        lastIndex: Int,
        maxPriorTests: Int = 1
    ): List<ZoneRetestHit> {
        val maxTests = maxPriorTests + 1
        val hits = ArrayList<ZoneRetestHit>()
        for (i in zones.indices) {
            val z = zones[i]
            if (z.lastTestIndex != lastIndex || z.tests > maxTests) continue
            val prior = (z.tests - 1).coerceAtLeast(0)
            hits += ZoneRetestHit(z, prior, SupplyDemandZones.freshnessPoints(prior) + z.score.legOut + z.score.base)
        }
        if (hits.size > 1) {
            hits.sortWith(compareByDescending<ZoneRetestHit> { it.scoreBefore }.thenByDescending { it.zone.startTimeMillis })
        }
        return hits
    }

    /**
     * Reusable per-scan session caching resampled timeframes and [MtfaEngine.FrameAnalysis]
     * (detected zones + trend) so overlapping MTFA presets (HIT/DIT/WIT/MIT) and back-to-back
     * evaluators (D/S Zone Retest + MTFA Setup) compute each timeframe at most once.
     */
    internal class FrameSession(
        val candlesByTimeframe: Map<Timeframe, List<Candle>>,
        val segment: MarketSegment?,
        val realHistory: Set<Timeframe>
    ) {
        private val frames = HashMap<Timeframe, List<Candle>?>()
        private val analyses = HashMap<Timeframe, MtfaEngine.FrameAnalysis?>()

        @Synchronized
        fun frame(tf: Timeframe): List<Candle>? {
            if (frames.containsKey(tf)) return frames[tf]
            val resolved = resolveFrame(tf, candlesByTimeframe, segment) { it in realHistory }
            frames[tf] = resolved
            return resolved
        }

        @Synchronized
        fun analysis(tf: Timeframe): MtfaEngine.FrameAnalysis? {
            if (analyses.containsKey(tf)) return analyses[tf]
            val list = frame(tf)
            val a = list?.let { MtfaEngine.FrameAnalysis(it) }
            analyses[tf] = a
            return a
        }

        fun latestRetests(tf: Timeframe, maxPriorTests: Int = 1): List<ZoneRetestHit> {
            val a = analysis(tf) ?: return emptyList()
            if (a.candles.size < 10) return emptyList()
            // FrameAnalysis.zones detects with maxTests = 2, which already includes all zones with
            // tests <= maxPriorTests + 1 whenever maxPriorTests <= 1.
            return if (maxPriorTests <= 1) {
                latestRetestsFromZones(a.zones, a.candles.lastIndex, maxPriorTests)
            } else {
                latestRetests(a.candles, maxPriorTests)
            }
        }
    }

    private const val SESSION_CACHE_SIZE = 4
    private val recentSessions = ArrayDeque<FrameSession>(SESSION_CACHE_SIZE)

    /**
     * Returns a cached [FrameSession] when the exact same candle map reference, segment and
     * real-history set are evaluated back-to-back (e.g. DsZoneRetestEvaluator -> MtfaSetupEvaluator
     * inside CompositeSignalEngine).
     */
    internal fun sessionFor(
        candlesByTimeframe: Map<Timeframe, List<Candle>>,
        segment: MarketSegment?,
        realHistory: Set<Timeframe>
    ): FrameSession {
        synchronized(recentSessions) {
            for (s in recentSessions) {
                if (s.candlesByTimeframe === candlesByTimeframe &&
                    s.realHistory === realHistory &&
                    s.segment == segment
                ) {
                    return s
                }
            }
            val created = FrameSession(candlesByTimeframe, segment, realHistory)
            if (recentSessions.size >= SESSION_CACHE_SIZE) recentSessions.removeFirst()
            recentSessions.addLast(created)
            return created
        }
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
        val htf = resolveFrame(preset.higher, candlesByTimeframe, segment, isReal) ?: return null
        val itf = resolveFrame(preset.intermediate, candlesByTimeframe, segment, isReal) ?: return null
        val ltf = resolveFrame(preset.lower, candlesByTimeframe, segment, isReal) ?: return null
        return Triple(htf, itf, ltf)
    }

    private fun resolveFrame(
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
