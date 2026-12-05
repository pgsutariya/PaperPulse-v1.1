package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Random

/**
 * Suite-level invariants across every detector ported from the *Master Institutional Supply-Demand &
 * Price Action Trading Systems* manual.
 *
 * Hand-built fixtures prove that a setup fires on the shape it is meant to fire on (see
 * [InstitutionalManualSetupsTest]). These tests cover the other half of the risk surface, which is
 * where a detector of this kind actually tends to fail:
 *
 *  - **crashes** on degenerate input — empty series, a single bar, fewer bars than the lookback, a
 *    flatline with zero range, or a long random walk that happens to hit an unguarded index;
 *  - **incoherent geometry** — a stop on the winning side of the entry, a target behind the entry,
 *    a zero risk distance, an out-of-range confidence, or an inverted zone;
 *  - **timeframe leakage** — emitting on a timeframe the setup does not support.
 *
 * Every detector is exercised against many generated series, so a regression in any one of them
 * fails here even though no single fixture describes its pattern.
 */
class ManualSetupsSuiteTest {

    private val base: Instant = Instant.ofEpochSecond(1_767_225_600L)

    /** Every manual setup registered with the engine, paired with its PatternType. */
    private val detectors: List<PatternDetector> = PatternSignalEngine.defaultDetectors()

    private val manualTypes = listOf(
        PatternType.COB,
        PatternType.EMA30_DUAL,
        PatternType.CANDLE_CHARACTER,
        PatternType.BODY_SEAM,
        PatternType.BREAKER_BLOCK,
        PatternType.BFVG_TRAP,
        PatternType.PDH_PDL_SWEEP,
        PatternType.NEEDED_VOLUME,
        PatternType.IRL_ERL,
        PatternType.OCL,
        PatternType.CLASSIC_AV,
        PatternType.NECKLINE_MITIGATION,
        PatternType.DOUBLE_CHOCH,
        PatternType.CURVE_LINE,
        PatternType.TIME_MATCHED_RANGE,
        PatternType.QFL,
        PatternType.SR_PRO
    )

    // ------------------------------------------------------------------ series generators

    private fun candle(index: Int, o: Double, h: Double, l: Double, c: Double, step: Long): Candle =
        Candle(
            timestamp = base.plusSeconds(index * step),
            open = o,
            high = h,
            low = l,
            close = c,
            volume = 10_000.0 + index
        )

    /** Seeded random walk with plausible OHLC geometry. */
    private fun randomWalk(seed: Long, size: Int, stepSeconds: Long): List<Candle> {
        val rnd = Random(seed)
        var px = 100.0 + rnd.nextInt(400)
        val out = mutableListOf<Candle>()
        for (i in 0 until size) {
            val drift = (rnd.nextDouble() - 0.48) * 2.5
            val open = px
            val close = (open + drift).coerceAtLeast(1.0)
            val wickUp = rnd.nextDouble() * 1.5
            val wickDown = rnd.nextDouble() * 1.5
            out += candle(
                index = i,
                o = open,
                h = maxOf(open, close) + wickUp,
                l = (minOf(open, close) - wickDown).coerceAtLeast(0.5),
                c = close,
                step = stepSeconds
            )
            px = close
        }
        return out
    }

    /** Zero-range flatline: every wick ratio and body ratio divides by zero if unguarded. */
    private fun flatline(size: Int, stepSeconds: Long): List<Candle> =
        (0 until size).map { candle(it, 100.0, 100.0, 100.0, 100.0, stepSeconds) }

    /** Monotonic ramp with no pullbacks at all. */
    private fun ramp(size: Int, stepSeconds: Long, up: Boolean): List<Candle> =
        (0 until size).map { i ->
            val o = if (up) 100.0 + i else 500.0 - i
            val c = if (up) o + 0.8 else o - 0.8
            candle(i, o, maxOf(o, c) + 0.1, minOf(o, c) - 0.1, c, stepSeconds)
        }

    private fun context(
        candles: List<Candle>,
        timeframe: Timeframe,
        segment: MarketSegment = MarketSegment.CRYPTO,
        symbol: String = "BTCUSDT"
    ) = PatternDetectionContext(
        symbol = symbol,
        segment = segment,
        timeframe = timeframe,
        closedCandles = candles
    )

    /** Every series shape worth throwing at a detector, across the timeframe band. */
    private fun allSeries(stepSeconds: Long): List<Pair<String, List<Candle>>> = listOf(
        "empty" to emptyList(),
        "single" to listOf(candle(0, 100.0, 101.0, 99.0, 100.5, stepSeconds)),
        "three" to (0 until 3).map { candle(it, 100.0, 101.0, 99.0, 100.5, stepSeconds) },
        "short-10" to randomWalk(7L, 10, stepSeconds),
        "flat-40" to flatline(40, stepSeconds),
        "ramp-up-60" to ramp(60, stepSeconds, up = true),
        "ramp-down-60" to ramp(60, stepSeconds, up = false),
        "walk-a-320" to randomWalk(11L, 320, stepSeconds),
        "walk-b-320" to randomWalk(29L, 320, stepSeconds),
        "walk-c-150" to randomWalk(43L, 150, stepSeconds),
        // Known-firing shape, so the geometry sweep below can never pass vacuously. This is the
        // same Central Zone continuation fixture asserted bar-by-bar in InstitutionalManualSetupsTest.
        "central-zone" to centralZoneSeries(stepSeconds)
    )

    /**
     * 18 bearish filler bars, 3 green Marubozu impulse candles, a single red interrupting candle
     * (the Central Order Block), one inside bar, then a full-body breakout above the box.
     */
    private fun centralZoneSeries(stepSeconds: Long): List<Candle> {
        val out = mutableListOf<Candle>()
        for (i in 0 until 18) out += candle(i, 100.2, 101.0, 99.0, 100.0, stepSeconds)
        out += candle(18, 100.0, 102.1, 99.9, 102.0, stepSeconds)
        out += candle(19, 102.0, 104.1, 101.9, 104.0, stepSeconds)
        out += candle(20, 104.0, 106.1, 103.9, 106.0, stepSeconds)
        out += candle(21, 106.0, 106.1, 104.9, 105.0, stepSeconds)
        out += candle(22, 105.0, 105.6, 104.95, 105.4, stepSeconds)
        out += candle(23, 106.5, 107.6, 106.3, 107.5, stepSeconds)
        return out
    }

    private fun context(
        candles: List<Candle>,
        timeframe: Timeframe,
        segment: MarketSegment = MarketSegment.CRYPTO,
        symbol: String = "BTCUSDT"
    ) = PatternDetectionContext(
        symbol = symbol,
        segment = segment,
        timeframe = timeframe,
        closedCandles = candles
    )

    /** Every series shape worth throwing at a detector, across the timeframe band. */
    private fun allSeries(stepSeconds: Long): List<Pair<String, List<Candle>>> = listOf(
        "empty" to emptyList(),
        "single" to listOf(candle(0, 100.0, 101.0, 99.0, 100.5, stepSeconds)),
        "three" to (0 until 3).map { candle(it, 100.0, 101.0, 99.0, 100.5, stepSeconds) },
        "short-10" to randomWalk(7L, 10, stepSeconds),
        "flat-40" to flatline(40, stepSeconds),
        "ramp-up-60" to ramp(60, stepSeconds, up = true),
        "ramp-down-60" to ramp(60, stepSeconds, up = false),
        "walk-a-320" to randomWalk(11L, 320, stepSeconds),
        "walk-b-320" to randomWalk(29L, 320, stepSeconds),
        "walk-c-150" to randomWalk(43L, 150, stepSeconds),
        // Known-firing shape, so the geometry sweep below can never pass vacuously.
        "sr-pro-box" to srProBoxSeries(stepSeconds)
    )

    /** Zig-zag uptrend closed by a displacement Marubozu through the last swing high. */
    private fun srProBoxSeries(stepSeconds: Long): List<Candle> {
        val out = mutableListOf<Candle>()
        var px = 100.0
        for (i in 0 until 14) {
            val up = i % 2 == 0
            val o = px
            val c = if (up) o + 1.6 else o - 0.6
            out += candle(i, o, maxOf(o, c) + 0.2, minOf(o, c) - 0.2, c, stepSeconds)
            px = c
        }
        val priorHigh = out.maxOf { it.high }
        val c = priorHigh + 3.0
        out += candle(14, px, c + 0.08, px - 0.08, c, stepSeconds)
        return out
    }

    // ------------------------------------------------------------------ registry

    @Test
    fun `all manual setups are registered exactly once`() {
        val registered = detectors.map { it.patternType }
        manualTypes.forEach { type ->
            assertEquals(
                "$type must be registered exactly once in PatternSignalEngine.defaultDetectors()",
                1,
                registered.count { it == type }
            )
        }
        assertEquals("No detector may be registered twice", registered.size, registered.toSet().size)
    }

    @Test
    fun `every PatternType has a display label and short label`() {
        PatternType.entries.forEach { type ->
            assertTrue("$type needs a display name", type.displayName.isNotBlank())
            assertTrue("$type needs a short label", type.shortLabel.isNotBlank())
        }
    }

    @Test
    fun `every registered detector declares at least one supported timeframe`() {
        detectors.forEach { d ->
            assertTrue(
                "${d.patternType} declares no supported timeframes",
                d.supportedTimeframes.isNotEmpty()
            )
        }
    }

    // ------------------------------------------------------------------ robustness

    @Test
    fun `no detector throws on degenerate or random series`() {
        for (tf in Timeframe.entries) {
            for ((name, series) in allSeries(tf.durationMillis / 1000L)) {
                for (d in detectors) {
                    try {
                        d.detect(context(series, tf))
                    } catch (t: Throwable) {
                        throw AssertionError(
                            "${d.patternType} threw on series '$name' at ${tf.label}: $t",
                            t
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `no detector throws for any market segment`() {
        val series = randomWalk(97L, 300, 300L)
        for (segment in MarketSegment.entries) {
            for (d in detectors) {
                try {
                    d.detect(context(series, Timeframe.M5, segment = segment))
                } catch (t: Throwable) {
                    throw AssertionError("${d.patternType} threw for $segment: $t", t)
                }
            }
        }
    }

    // ------------------------------------------------------------------ geometry invariants

    @Test
    fun `every emitted signal has coherent trade geometry`() {
        var emitted = 0
        for (tf in listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15, Timeframe.M30, Timeframe.H1)) {
            for ((name, series) in allSeries(tf.durationMillis / 1000L)) {
                for (d in detectors) {
                    val result = d.detect(context(series, tf))
                    for (s in result.signals) {
                        emitted++
                        val where = "${s.patternType} on '$name' @ ${tf.label}"

                        assertTrue("$where: risk distance must be positive", s.riskDistance > 0.0)
                        assertTrue("$where: entry must be finite", s.entryPrice.isFinite())
                        assertTrue("$where: stop must be finite", s.stopLoss.isFinite())
                        assertTrue("$where: target1 must be finite", s.target1.isFinite())
                        assertTrue("$where: target2 must be finite", s.target2.isFinite())
                        assertTrue("$where: entry must be positive", s.entryPrice > 0.0)

                        if (s.side == TradeSide.LONG) {
                            assertTrue("$where: long stop must sit below entry", s.stopLoss < s.entryPrice)
                            assertTrue("$where: long target1 must sit above entry", s.target1 > s.entryPrice)
                        } else {
                            assertTrue("$where: short stop must sit above entry", s.stopLoss > s.entryPrice)
                            assertTrue("$where: short target1 must sit below entry", s.target1 < s.entryPrice)
                        }

                        assertTrue(
                            "$where: confidence must be 0..100 but was ${s.confidenceScore}",
                            s.confidenceScore in 0..100
                        )
                        assertTrue("$where: risk percent must be finite", s.riskPercent.isFinite())
                        assertTrue("$where: signal needs a rationale", s.reasons.isNotEmpty())
                        assertTrue("$where: id must be non-blank", s.id.isNotBlank())
                        assertEquals("$where: signal type must match the detector", d.patternType, s.patternType)

                        s.zone?.let { z ->
                            assertTrue("$where: zone high must be >= low", z.high >= z.low)
                        }
                    }
                    for (z in result.zones) {
                        assertTrue(
                            "${d.patternType} on '$name': zone high must be >= low",
                            z.high >= z.low
                        )
                        assertEquals(
                            "${d.patternType} on '$name': zone type must match the detector",
                            d.patternType,
                            z.patternType
                        )
                    }
                }
            }
        }
        // Guard against the suite silently passing because nothing ever fired.
        assertTrue("The generated series should trigger at least a few setups", emitted > 0)
    }

    @Test
    fun `detectors never emit on an unsupported timeframe`() {
        val series = randomWalk(53L, 320, 300L)
        for (d in detectors) {
            val unsupported = Timeframe.entries.filter { it !in d.supportedTimeframes }
            for (tf in unsupported) {
                val result = d.detect(context(series, tf))
                assertTrue(
                    "${d.patternType} emitted a signal on unsupported timeframe ${tf.label}",
                    result.signals.isEmpty()
                )
            }
        }
    }

    @Test
    fun `flat and tiny series never produce signals`() {
        for (d in detectors) {
            for (tf in d.supportedTimeframes) {
                val step = tf.durationMillis / 1000L
                assertTrue(
                    "${d.patternType} fired on an empty series",
                    d.detect(context(emptyList(), tf)).signals.isEmpty()
                )
                assertTrue(
                    "${d.patternType} fired on a zero-range flatline",
                    d.detect(context(flatline(60, step), tf)).signals.isEmpty()
                )
            }
        }
    }

    // ------------------------------------------------------------------ focused behaviour

    @Test
    fun `breaker block requires confirmation rather than a blind tap`() {
        // A demand block that gets violated, then merely touched again with no confirmation candle.
        val out = mutableListOf<Candle>()
        for (i in 0 until 6) out += candle(i, 100.0, 100.6, 99.4, 100.1, 300L)
        out += candle(6, 100.0, 100.2, 96.0, 96.4, 300L)
        out += candle(7, 96.4, 100.5, 96.3, 100.4, 300L)
        for (i in 8 until 12) out += candle(i, 100.4, 101.0, 99.8, 100.5, 300L)
        // Body closes clean through the block: it inverts to supply.
        out += candle(12, 99.0, 99.1, 94.0, 94.2, 300L)
        for (i in 13 until 16) out += candle(i, 94.2, 94.8, 93.6, 94.3, 300L)
        // Price drifts back into the inverted block with an ordinary bullish bar: that bar is
        // neither a Shooting Star, a bearish engulfing nor an Evening Star, so the manual's
        // confirmation rule must block entry.
        out += candle(16, 96.0, 99.5, 95.9, 99.4, 300L)

        val result = BreakerBlockDetector().detect(context(out, Timeframe.M5))
        assertTrue(
            "A blind tap of inverted supply must not produce a signal without confirmation",
            result.signals.isEmpty()
        )
    }
}
