package com.example.domain.calendar

import com.example.domain.model.MarketSegment

/**
 * How close the next market-moving event is, and whether that is close enough to stop arming.
 *
 * This is the part of the economic calendar that earns its place. A list of releases is mildly
 * interesting; knowing that CPI prints in nine minutes is the difference between a read and a coin
 * flip, because the next candle is decided by a number nobody has seen yet rather than by anything
 * in the chart.
 *
 * Pure functions over a list of events so the whole thing is unit-testable: no clock, no repository,
 * no coroutines.
 */
object EventRiskWindow {

    /**
     * Minutes before a high-impact event in which a new setup is not armed.
     *
     * Fifteen is chosen to match the shortest tracked tier: a scalp has fifteen minutes to trigger
     * ([com.example.domain.score.TierPolicies]), so inside this window even the fastest tier cannot
     * complete its wait before the print lands. A shorter blackout would arm setups whose entire
     * life is spent on the far side of the event.
     */
    const val BLACKOUT_BEFORE_MINUTES = 15L

    /**
     * Minutes after a high-impact event in which a new setup is still not armed.
     *
     * Shorter than the lead-in because the uncertainty resolves on release; what is left is the
     * spread blowout and the first whipsaw, which is minutes rather than a quarter of an hour.
     */
    const val BLACKOUT_AFTER_MINUTES = 10L

    private const val MINUTE_MILLIS = 60_000L

    /**
     * The next high-impact event relevant to [segment], or null when there is none ahead in
     * [events].
     *
     * "Ahead" is inclusive of an event happening exactly now, so a release at the current instant
     * is still reported rather than falling through the gap between past and future.
     */
    fun nextHighImpact(
        events: List<EconomicEvent>,
        segment: MarketSegment?,
        nowMillis: Long
    ): EconomicEvent? = events
        .asSequence()
        .filter { it.importance.isHighImpact }
        .filter { EventRelevance.isRelevant(it, segment) }
        .filter { it.timestampMillis >= nowMillis }
        .minByOrNull { it.timestampMillis }

    /**
     * Whole minutes until [nextHighImpact], or null when nothing relevant is scheduled.
     *
     * Rounded **down**, so a release 59 seconds away reports 0 rather than 1. Reporting the
     * optimistic number here is what would let a caller think it had a minute it does not have.
     */
    fun minutesUntilNextHighImpact(
        events: List<EconomicEvent>,
        segment: MarketSegment?,
        nowMillis: Long
    ): Long? = nextHighImpact(events, segment, nowMillis)
        ?.let { (it.timestampMillis - nowMillis) / MINUTE_MILLIS }

    /**
     * The high-impact event whose blackout window contains [nowMillis], or null when none does.
     *
     * Returns the event rather than a boolean so a caller can say which release it is standing down
     * for. An unexplained refusal to arm is indistinguishable from a bug.
     */
    fun blackoutEvent(
        events: List<EconomicEvent>,
        segment: MarketSegment?,
        nowMillis: Long,
        beforeMinutes: Long = BLACKOUT_BEFORE_MINUTES,
        afterMinutes: Long = BLACKOUT_AFTER_MINUTES
    ): EconomicEvent? = events
        .asSequence()
        .filter { it.importance.isHighImpact }
        .filter { EventRelevance.isRelevant(it, segment) }
        .filter {
            val from = it.timestampMillis - beforeMinutes * MINUTE_MILLIS
            val to = it.timestampMillis + afterMinutes * MINUTE_MILLIS
            nowMillis in from..to
        }
        // The nearest event wins when windows overlap, which is common: a rate decision and its
        // press conference are separate rows an hour apart.
        .minByOrNull { kotlin.math.abs(it.timestampMillis - nowMillis) }

    fun isInBlackout(
        events: List<EconomicEvent>,
        segment: MarketSegment?,
        nowMillis: Long,
        beforeMinutes: Long = BLACKOUT_BEFORE_MINUTES,
        afterMinutes: Long = BLACKOUT_AFTER_MINUTES
    ): Boolean = blackoutEvent(events, segment, nowMillis, beforeMinutes, afterMinutes) != null

    /**
     * Events relevant to [segment] in the next [horizonMillis], soonest first.
     *
     * Already-released rows are kept while they are still inside the horizon looking backwards by
     * [LOOKBACK_MILLIS]: the actual against the forecast is the most useful thing on the screen for
     * the half hour after a print, and dropping the row the instant it fires removes exactly that.
     */
    fun upcoming(
        events: List<EconomicEvent>,
        segment: MarketSegment?,
        nowMillis: Long,
        horizonMillis: Long = DEFAULT_HORIZON_MILLIS
    ): List<EconomicEvent> = events
        .filter { EventRelevance.isRelevant(it, segment) }
        .filter { it.timestampMillis in (nowMillis - LOOKBACK_MILLIS)..(nowMillis + horizonMillis) }
        .sortedBy { it.timestampMillis }

    const val DEFAULT_HORIZON_MILLIS: Long = 7L * 24 * 60 * 60 * 1000
    const val LOOKBACK_MILLIS: Long = 60L * 60 * 1000

    /**
     * Whether the connected feed can actually see the events that matter to [segment].
     *
     * Not a formality. The only keyless economic-calendar feed reachable from the app publishes no
     * INR rows at all, so it cannot see an RBI policy decision — the single most important scheduled
     * event for an NSE or MCX setup. A blackout gate driven by that feed would be *silent* for
     * Indian segments while looking, from the outside, exactly like a gate that was working.
     *
     * So the gate is applied only where coverage is real (see
     * [com.example.data.scan.ScheduledScanRunner]), and the calendar screen says so in as many words
     * for the segments where it is not. Half a safety net that nobody is told about is worse than
     * none.
     */
    fun hasFeedCoverage(segment: MarketSegment?, coveredRegions: Set<EventRegion>): Boolean =
        EventRelevance.regionsFor(segment).all { it in coveredRegions }
}
