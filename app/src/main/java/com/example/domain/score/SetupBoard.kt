package com.example.domain.score

import kotlin.math.abs

/**
 * Arranges tracked setups and chain scores into what a screen needs to show.
 *
 * Pure, and kept out of the ViewModel on purpose: a dashboard's value is entirely in whether its
 * numbers are right, and arithmetic buried in a Compose state holder cannot be tested without an
 * Android runtime. Everything here is a plain function over the tracker's own records.
 */
object SetupBoard {

    /** Open setups, ordered the way a trader scans them. */
    fun openOrdered(setups: List<TrackedSetup>): List<TrackedSetup> =
        setups.sortedWith(
            // Live trades first — those have money at risk. Within each group, the ones furthest up
            // the ladder lead, then the newest. A list sorted by symbol would bury the one position
            // that needs attention among forty that do not.
            compareByDescending<TrackedSetup> { it.status.isTriggered }
                .thenByDescending { ladderRank(it.status) }
                .thenByDescending { it.armedAtMillis }
        )

    private fun ladderRank(status: SetupStatus): Int = when (status) {
        SetupStatus.AT_T2 -> 3
        SetupStatus.AT_T1 -> 2
        SetupStatus.ACTIVE -> 1
        else -> 0
    }

    /** Closed setups, newest first. */
    fun journalOrdered(setups: List<TrackedSetup>): List<TrackedSetup> =
        setups.sortedByDescending { it.closedAtMillis ?: it.armedAtMillis }

    /** One tier's record over a set of closed setups. */
    data class TierRow(
        val tier: SetupTier,
        val tally: SetupTracker.Tally,
        val openCount: Int,
        /** Average R across triggered setups, or null when none have triggered yet. */
        val expectancyR: Double?,
        /** Share of triggered setups that ended positive, 0-100, or null when none have. */
        val hitRatePercent: Int?
    )

    /**
     * Per-tier performance.
     *
     * Expectancy is reported alongside the hit rate because either alone misleads: a tier can win
     * four trades in five and still lose money if the fifth gives back more than the four made,
     * which is the specific failure mode a three-target ladder is prone to.
     */
    fun tierRows(open: List<TrackedSetup>, closed: List<TrackedSetup>): List<TierRow> =
        SetupTier.ordered.map { tier ->
            val tierClosed = closed.filter { it.tier == tier }
            val triggered = tierClosed.filter { it.status.isTriggered }
            val tally = SetupTracker.tally(tierClosed)
            TierRow(
                tier = tier,
                tally = tally,
                openCount = open.count { it.tier == tier },
                expectancyR = if (triggered.isEmpty()) {
                    null
                } else {
                    round2(triggered.sumOf { it.resultR } / triggered.size)
                },
                hitRatePercent = if (triggered.isEmpty()) {
                    null
                } else {
                    (100.0 * triggered.count { it.resultR > 0.1 } / triggered.size).toInt()
                }
            )
        }

    /** Headline numbers across every tier. */
    data class Summary(
        val openCount: Int,
        val liveCount: Int,
        val tally: SetupTracker.Tally,
        val expectancyR: Double?,
        /** Worst single excursion still open, in R; null when nothing is live. */
        val worstOpenDrawdownR: Double?
    )

    fun summary(open: List<TrackedSetup>, closed: List<TrackedSetup>): Summary {
        val triggered = closed.filter { it.status.isTriggered }
        val live = open.filter { it.status.isTriggered }
        return Summary(
            openCount = open.size,
            liveCount = live.size,
            tally = SetupTracker.tally(closed),
            expectancyR = if (triggered.isEmpty()) null else round2(triggered.sumOf { it.resultR } / triggered.size),
            // Reported from MAE, not from the current price: a trade sitting at break-even having
            // been two R underwater is not the same risk as one that never moved, and only the
            // excursion record remembers the difference.
            worstOpenDrawdownR = live.minOfOrNull { it.mae }
        )
    }

    /** Closed setups from one session date, for a day's summary. */
    fun closedOn(setups: List<TrackedSetup>, sessionDate: String, zoneDates: (Long) -> String): List<TrackedSetup> =
        setups.filter { setup ->
            val closedAt = setup.closedAtMillis ?: return@filter false
            zoneDates(closedAt) == sessionDate
        }

    /**
     * Chain scores ordered by conviction — strongest directional read first, regardless of side.
     *
     * Sorting by the signed score would put every bearish read at the bottom, which is the opposite
     * of useful: a -80 is as actionable as a +80.
     */
    fun <T> byConviction(scores: List<T>, score: (T) -> Int): List<T> =
        scores.sortedByDescending { abs(score(it)) }

    private fun round2(x: Double): Double = Math.round(x * 100.0) / 100.0
}
