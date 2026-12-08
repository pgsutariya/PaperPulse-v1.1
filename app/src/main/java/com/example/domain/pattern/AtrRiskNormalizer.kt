package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import kotlin.math.abs
import kotlin.math.max

/**
 * Clamps a detector's stop into the band the instrument's own volatility allows, and moves its
 * targets with it.
 *
 * [InstrumentRiskProfile] and [MicroSLCalculator.resolveProfile] already know what a sane stop is
 * worth on an equity, an index, a bullion contract or an FX pair. The problem was reach: of the 35
 * registered detectors only four ran their stop through that machinery. The other thirty-one
 * derived a stop from structure alone — a swing extreme, a zone edge, a seam — which is a perfectly
 * good *shape* for a stop and says nothing about whether the distance makes sense for the contract
 * it is on.
 *
 * The consequence was not subtle. A structural stop eight ticks under a swing low is a reasonable
 * equity stop and absurd on CRUDEOIL, where the same eight ticks is inside a single bar's noise;
 * run the other way, a stop placed off a daily swing on an FX major can be an order of magnitude
 * wider than the move being traded. Both produce a plausible-looking signal whose risk figure means
 * nothing, and both were reaching the tracker and the journal.
 *
 * Fixing it here rather than in thirty-one detectors is deliberate. Each detector keeps owning the
 * thing it actually knows — where the structure is, and what R-multiples its setup is worth — while
 * the instrument's volatility band is applied once, in the one place every signal already passes
 * through.
 *
 * Pure functions over candles; no clock, no repository, no Android.
 */
object AtrRiskNormalizer {

    /** Bars of ATR. Fourteen is what every other ATR reading in the app uses. */
    const val ATR_PERIOD = 14

    /**
     * Rescales [signals] so each one's risk sits inside its instrument's ATR band.
     *
     * Returns the signals untouched when there is not enough history for an ATR. That is the honest
     * answer rather than a fallback: without a volatility estimate there is nothing to clamp
     * against, and substituting a percentage of price would reintroduce exactly the
     * instrument-blind sizing this exists to remove.
     */
    fun normalize(
        signals: List<PatternSignal>,
        candles: List<Candle>,
        symbol: String,
        segment: MarketSegment?
    ): List<PatternSignal> {
        if (signals.isEmpty()) return signals
        val atr = latestAtr(candles) ?: return signals
        val profile = MicroSLCalculator.resolveProfile(symbol, segment)
        return signals.map { normalize(it, atr, profile) }
    }

    /** Most recent usable ATR reading, or null when the history is too short to have one. */
    fun latestAtr(candles: List<Candle>, period: Int = ATR_PERIOD): Double? =
        TechnicalIndicators.atr(candles, period)
            .lastOrNull { it != null && it.isFinite() && it > 0.0 }

    /**
     * One signal, rescaled.
     *
     * Risk is clamped into `[minRisk, maxRisk]` and every target is moved by the *same* factor the
     * risk moved by. Scaling rather than re-deriving is what preserves each detector's intent: a
     * setup written for 1:1.5 stays 1:1.5 after its stop is widened, where recomputing targets from
     * a default R-multiple would quietly overwrite the one judgement the detector was making.
     *
     * A signal already inside the band is returned as-is — the same object, not a copy — which also
     * makes this idempotent. Running it twice cannot drift a stop, so the four detectors that
     * already size through [MicroSLCalculator] pass through untouched.
     */
    fun normalize(
        signal: PatternSignal,
        atr: Double,
        profile: InstrumentRiskProfile
    ): PatternSignal {
        val entry = signal.entryPrice
        if (!entry.isFinite() || entry <= 0.0 || !atr.isFinite() || atr <= 0.0) return signal

        val risk = abs(entry - signal.stopLoss)
        if (!risk.isFinite() || risk <= 0.0) return signal

        val minRisk = max(atr * profile.minRiskAtrMultiplier, entry * profile.minRiskPct)
        val maxRisk = max(minRisk, atr * profile.maxRiskAtrMultiplier)
        val clamped = risk.coerceIn(minRisk, maxRisk)
        if (clamped == risk) return signal

        val scale = clamped / risk
        // The stop's direction comes from where the detector put it, not from `side`. A detector
        // that disagrees with its own side is already broken, and silently flipping its stop to the
        // "correct" side of the entry would hide that rather than surface it.
        val stopBelow = signal.stopLoss < entry
        val stop = if (stopBelow) entry - clamped else entry + clamped

        return signal.copy(
            stopLoss = stop.coerceAtLeast(MIN_PRICE),
            target1 = scaleTarget(entry, signal.target1, scale),
            target2 = scaleTarget(entry, signal.target2, scale),
            target3 = scaleTarget(entry, signal.target3, scale),
            // Restated, not left as the detector reported them. A signal whose riskDistance
            // disagrees with its own entry and stop is worse than one with a bad stop: every R
            // figure downstream — the tracker's ladder, the journal's expectancy, the position
            // sizer — is computed from these two numbers.
            riskDistance = clamped,
            riskPercent = clamped / entry * 100.0
        )
    }

    /**
     * Moves one target by [scale] of its distance from the entry.
     *
     * A target at or behind the entry is left alone: scaling a zero or negative distance produces a
     * target that is still wrong, and a detector that emitted one has a problem this function
     * should not paper over.
     */
    private fun scaleTarget(entry: Double, target: Double, scale: Double): Double {
        if (!target.isFinite()) return target
        val distance = target - entry
        if (distance == 0.0) return target
        return (entry + distance * scale).coerceAtLeast(MIN_PRICE)
    }

    /** Floor matching [MicroSLCalculator]'s, so a rescaled level can never go non-positive. */
    private const val MIN_PRICE = 1e-6
}
