package com.example.domain.score

/**
 * The reference level the skew factor measures against.
 *
 * Absolute risk reversal is mostly a structural artefact: index puts are persistently richer than
 * calls because people hedge, so a reading of +1.8 IV points says almost nothing on its own. What
 * carries information is the *change* from where this underlying normally sits. That reference has
 * to be learned, which means the factor cannot vote on the first run and must say so rather than
 * guessing at a baseline of zero — a zero baseline would read ordinary hedging demand as a fresh
 * bearish shift on every single underlying.
 *
 * The median, not the mean: a single garbage IV from a thin far-month strike would drag a mean for
 * the rest of the day.
 */
object SkewBaseline {

    /** Readings kept per underlying and expiry — about two days of five-minute scans. */
    const val MAX_SAMPLES = 24

    /** Readings needed before the baseline is trusted enough to vote on. */
    const val MIN_SAMPLES = 6

    /**
     * The baseline from [samples], newest-first or oldest-first alike, or null while there are too
     * few to be meaningful.
     */
    fun of(samples: List<Double>): Double? {
        val usable = samples.filter { it.isFinite() }
        if (usable.size < MIN_SAMPLES) return null
        val sorted = usable.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    /** [samples] plus [reading], oldest dropped once the window is full. */
    fun append(samples: List<Double>, reading: Double): List<Double> {
        if (!reading.isFinite()) return samples
        return (samples + reading).takeLast(MAX_SAMPLES)
    }

    /** How many more readings are needed before the factor can vote. */
    fun samplesRemaining(samples: List<Double>): Int =
        (MIN_SAMPLES - samples.count { it.isFinite() }).coerceAtLeast(0)
}
