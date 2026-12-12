package com.example.data.scan

import com.example.data.alerts.AlertScannerService
import com.example.data.notifications.TradeNotificationManager
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.MarketDataRepository
import com.example.data.score.OptionScoreService
import com.example.data.signal.CandleAggregator
import com.example.domain.analysis.SessionCalendar
import com.example.domain.calendar.EconomicCalendarRepository
import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventRiskWindow
import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.TradeSide
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.ChainTierProposals
import com.example.domain.score.CompositeScore
import com.example.domain.score.SetupProposals
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TierPolicies
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Performs one scheduled scan: resolve the universe, evaluate the pattern detectors over it, run
 * the alert rules, follow everything already armed, and raise a pop-up for anything new.
 *
 * Deliberately built on [PatternSignalService] and [AlertScannerService] rather than re-running
 * detectors itself. Both already own deduplication, feed-health gating and persistence; a second
 * evaluation path would duplicate the first and drift from it.
 */
@Singleton
class ScheduledScanRunner @Inject constructor(
    private val patternSignalService: PatternSignalService,
    private val alertScannerService: AlertScannerService,
    private val marketDataRepository: MarketDataRepository,
    private val notificationManager: TradeNotificationManager,
    private val candleAggregator: CandleAggregator,
    private val setupTracker: SetupTrackerRepository,
    private val optionScoreService: OptionScoreService,
    private val economicCalendar: EconomicCalendarRepository
) {

    private val cycle = AtomicLong(0L)
    private val notified = LinkedHashSet<String>()
    private val trackerMutex = Mutex()
    private val liveBridgeStarted = AtomicBoolean(false)

    /** What one scan did, for logging and for the service's status line. */
    data class ScanOutcome(
        val cycle: Long,
        val symbolsScanned: Int,
        val setupsFound: Int,
        val alertsFired: Int,
        /** Setups armed, triggered, advanced or closed on this run. */
        val setupsTracked: Int = 0,
        /** Option chains refreshed and scored on this run. */
        val chainsScored: Int = 0,
        val skipped: Boolean = false
    )

    /**
     * Subscribes to live closed-candle pattern batches so signals emitted in real time (or from a
     * manual Signals scan) immediately feed [SetupTrackerRepository] instead of waiting for the
     * next 5-minute cycle or being dropped by engine deduplication.
     */
    fun startLiveBridge(scope: CoroutineScope) {
        if (!liveBridgeStarted.compareAndSet(false, true)) return
        scope.launch {
            patternSignalService.emittedBatches.collect { batch ->
                if (batch.isEmpty()) return@collect
                ingestLiveSignals(batch)
            }
        }
    }

    /**
     * Forwards a live signal batch into the setup tracker for segments whose regular session is
     * open, keeping NSE/BSE strictly quiet outside market hours.
     */
    suspend fun ingestLiveSignals(
        signals: List<PatternSignal>,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val openSegments = ScanSchedule.openSegments(nowMillis).toSet()
        if (openSegments.isEmpty()) return 0

        val eligible = signals.filter { it.segment in openSegments }
        if (eligible.isEmpty()) return 0

        val storedScores = freshStoredScores(nowMillis)
        val calendar = runCatching { economicCalendar.events.first() }.getOrDefault(emptyList())
        val allStoredBySymbol = runCatching {
            patternSignalService.signals.first().groupBy { it.symbol.uppercase(Locale.US) }
        }.getOrDefault(emptyMap())

        var totalTracked = 0
        for ((symbolKey, batchForSymbol) in eligible.groupBy { it.symbol.uppercase(Locale.US) }) {
            val sample = batchForSymbol.first()
            val merged = mergeActiveSignals(
                freshlyEmitted = batchForSymbol,
                stored = allStoredBySymbol[symbolKey].orEmpty(),
                segment = sample.segment,
                nowMillis = nowMillis
            )
            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = sample.symbol,
                    segment = sample.segment,
                    signals = merged,
                    nowMillis = nowMillis,
                    score = scoreFor(sample.symbol, storedScores),
                    calendar = calendar
                )
            }
        }
        return totalTracked
    }

    /** On-demand scan triggered from the Setups screen; respects the same market-hours guard. */
    suspend fun runManualScan(nowMillis: Long = System.currentTimeMillis()): ScanOutcome =
        runOnce(nowMillis)

    /**
     * Runs a scan if any scheduled market is open.
     *
     * Returns a skipped outcome outside market hours rather than scanning anyway: evaluating stale
     * candles produces setups against prices nobody can trade.
     */
    suspend fun runOnce(nowMillis: Long = System.currentTimeMillis()): ScanOutcome {
        val n = cycle.incrementAndGet()
        val openSegments = ScanSchedule.openSegments(nowMillis).toSet()
        if (openSegments.isEmpty()) {
            return ScanOutcome(n, symbolsScanned = 0, setupsFound = 0, alertsFired = 0, skipped = true)
        }

        val instruments = runCatching {
            marketDataRepository.instruments.first()
        }.getOrDefault(emptyList())
        val watchlist = instruments.map { it.symbol }
        val instrumentSegments = instruments.associate { it.symbol.uppercase(Locale.US) to it.segment }

        // The equity tier comes from the broker's scrip master — every stock with option contracts
        // — rather than a hand-maintained large-cap list. F&O membership is the liquidity filter a
        // scanner actually wants, and it is restated by a file the app already downloads daily.
        val foStocks = runCatching { optionScoreService.candidates(watchlist).rotating }
            .getOrDefault(emptyList())
        // Three tiers, not one rotation. The indices and the user's own watchlist are scanned
        // every cycle; the large-cap core sweeps in three cycles; the rest of the F&O universe
        // sweeps slowly behind them. Under the previous flat rotation a watchlist symbol and the
        // 180th F&O stock shared one queue, so a name the user had explicitly added was looked at
        // roughly every 105 minutes — twice a session, which is not tracking it.
        val tiers = ScanUniverse.tiers(watchlist, foStocks)
        val slice = ScanUniverse.slice(tiers, n)

        // Score Indian option chains whenever NSE, BSE, or MCX is open.
        // OptionScoreService.refreshCycle filters each underlying by its own exchange session
        // (via ChainRefreshPlan's isTradeable gate), so closed NSE/BSE chains are skipped during
        // MCX evening hours while live MCX commodity chains continue refreshing and scoring.
        val indiaOptionMarketsOpen = shouldRefreshIndianOptionChains(openSegments)
        val chainScores = if (indiaOptionMarketsOpen) {
            runCatching {
                optionScoreService.refreshCycle(
                    cycle = n,
                    watchlistSymbols = watchlist,
                    nowMillis = nowMillis
                ).scored
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        // Fall back to previously stored chain scores when a rotating symbol was not refreshed
        // during this cycle, so setups keep their latest option-chain context -- but only while
        // that context is still worth something. See [freshStoredScores].
        val effectiveScores = freshStoredScores(nowMillis) + chainScores

        // The calendar is refreshed here rather than on its own timer: this is the only place that
        // already runs on a market-hours clock. The repository enforces its own six-hour minimum
        // interval, so the five-minute cadence does not become five-minute polling of a feed that
        // rate-limits.
        runCatching { economicCalendar.refresh(nowMillis = nowMillis) }
        val calendar = runCatching { economicCalendar.events.first() }.getOrDefault(emptyList())

        // Snapshot persisted pattern signals once per cycle so signals previously emitted by the
        // live closed-candle listener (and deduplicated by PatternSignalEngine on later runs)
        // continue feeding SetupTracker's multi-run confirmation streaks for INTRADAY and TRADE.
        val storedSignalsBySymbol = runCatching {
            patternSignalService.signals.first().groupBy { it.symbol.uppercase(Locale.US) }
        }.getOrDefault(emptyMap())

        val found = mutableListOf<PatternSignal>()
        var tracked = 0
        var scannedCount = 0
        for (symbol in slice) {
            val segment = instrumentSegments[symbol.uppercase(Locale.US)]
                ?: ScanUniverse.defaultSegment(symbol)
            if (segment !in openSegments) continue
            scannedCount++
            val perSymbol = mutableListOf<PatternSignal>()
            for (timeframe in SCAN_TIMEFRAMES) {
                val outcome = runCatching {
                    patternSignalService.evaluateClosedHistory(
                        symbol = symbol,
                        segment = segment,
                        timeframe = timeframe,
                        nowMillis = nowMillis,
                        notifyLiveBridge = false
                    )
                }.getOrNull() ?: continue
                perSymbol += outcome.emittedSignals
            }
            found += perSymbol
            val activeSignals = mergeActiveSignals(
                freshlyEmitted = perSymbol,
                stored = storedSignalsBySymbol[symbol.uppercase(Locale.US)].orEmpty(),
                segment = segment,
                nowMillis = nowMillis
            )
            tracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, effectiveScores),
                    calendar = calendar
                )
            }
        }

        // Track all 5 purely option-chain-generated tiers (Trade, Intraday, Scalp, Sniper, Swing)
        // for every scored underlying whose market is currently open, isolated under ChainSetupScope.
        for ((underlying, chainScore) in effectiveScores) {
            val segment = instrumentSegments[underlying.uppercase(Locale.US)]
                ?: optionScoreService.segmentFor(underlying)
            if (segment !in openSegments) continue
            tracked += trackerMutex.withLock {
                trackChainUnderlying(
                    underlying = underlying,
                    segment = segment,
                    nowMillis = nowMillis,
                    score = chainScore,
                    calendar = calendar
                )
            }
        }

        val alerts = runCatching { alertScannerService.scanAllNow() }.getOrDefault(0)

        for (signal in found) {
            if (!markNotified(signal)) continue
            runCatching { notificationManager.notifySetup(titleFor(signal), bodyFor(signal)) }
        }

        return ScanOutcome(
            cycle = n,
            symbolsScanned = scannedCount,
            setupsFound = found.size,
            alertsFired = alerts,
            setupsTracked = tracked,
            chainsScored = chainScores.size
        )
    }

    /**
     * Runs the symbol's tracker for this interval and raises a pop-up for every state change.
     *
     * This runs even when the symbol produced no signal, because an already-armed setup still has to
     * be advanced, timed out or stopped. Skipping quiet symbols is exactly how a tracker ends up
     * reporting a trade that was closed hours earlier.
     */
    private suspend fun trackSymbol(
        symbol: String,
        segment: MarketSegment,
        signals: List<PatternSignal>,
        nowMillis: Long,
        score: CompositeScore?,
        calendar: List<EconomicEvent>
    ): Int {
        val candles = runCatching {
            candleAggregator.getCandles(symbol, includeInProgress = true)
        }.getOrNull() ?: return 0

        val latest = latestCandle(candles) ?: return 0
        val day = candles[Timeframe.D1]?.lastOrNull()

        // The gate is applied only where the connected feed can actually see the events that matter
        // to the segment. It publishes no INR rows, so for NSE / BSE / MCX it cannot see an RBI
        // decision — the one scheduled event an Indian setup most needs to dodge. Gating those
        // segments on it would look like protection and provide none, which is worse than leaving
        // them ungated and saying so on the calendar screen.
        val blackout = if (EventRiskWindow.hasFeedCoverage(segment, economicCalendar.coveredRegions)) {
            EventRiskWindow.blackoutEvent(calendar, segment, nowMillis)
        } else {
            null
        }

        val update = runCatching {
            setupTracker.run(
                symbol = symbol,
                segment = segment,
                nowMillis = nowMillis,
                spot = latest.close,
                dayHigh = day?.high,
                dayLow = day?.low,
                dayOpen = day?.open,
                // Nothing new is armed inside a high-impact event's blackout window, while
                // everything already open is still advanced, trailed and exited. A setup armed
                // ninety seconds before a CPI print is not a read of the chart; the next candle is
                // decided by a number nobody has seen. An empty proposal map is the path a quiet
                // symbol already takes, so this adds no new state.
                proposals = if (blackout == null) {
                    // Arm closed-candle pattern tiers (SCALP/INTRADAY/TRADE/SWING) with option-chain
                    // score attached as confluence for Signals -> Setups. Purely option-chain 5-tier
                    // setups are tracked separately in trackChainUnderlying() for Data Dash.
                    SetupProposals.fromSignals(signals, score)
                } else {
                    emptyMap()
                }
            )
        }.getOrNull() ?: return 0

        for (event in update.events) {
            val (title, body) = describe(event) ?: continue
            runCatching {
                notificationManager.notifySetup(
                    title = title,
                    body = body,
                    chainScoreAbs = event.setup.compositeScore?.let { kotlin.math.abs(it) }
                )
            }
        }
        return update.events.size
    }

    /**
     * Runs the 5-tier purely option-chain tracker (Trade, Intraday, Scalp, Sniper, Swing) for one
     * scored underlying using [ChainTierProposals] under [ChainSetupScope.trackerKey].
     */
    private suspend fun trackChainUnderlying(
        underlying: String,
        segment: MarketSegment,
        nowMillis: Long,
        score: CompositeScore,
        calendar: List<EconomicEvent>
    ): Int {
        val candles = runCatching {
            candleAggregator.getCandles(underlying, includeInProgress = true)
        }.getOrNull()
        val latest = candles?.let { latestCandle(it) }
        val liveQuoteInst = runCatching {
            val allInst = marketDataRepository.instruments.first()
            val quotesMap = allInst.associateBy { it.symbol.uppercase(Locale.US) }
            com.example.ui.components.resolveLiveInstrument(underlying, quotesMap, underlying)
        }.getOrNull()
        val liveLtp = liveQuoteInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
        val spot = liveLtp ?: latest?.close?.takeIf { it > 0.0 } ?: score.spot
        if (spot <= 0.0) return 0
        val day = candles?.get(Timeframe.D1)?.lastOrNull()
        val dayHigh = maxOf(day?.high ?: spot, liveQuoteInst?.dayHigh?.toDouble() ?: spot)
        val dayLow = minOf(day?.low ?: spot, liveQuoteInst?.dayLow?.toDouble()?.takeIf { it > 0.0 } ?: spot)

        val blackout = if (EventRiskWindow.hasFeedCoverage(segment, economicCalendar.coveredRegions)) {
            EventRiskWindow.blackoutEvent(calendar, segment, nowMillis)
        } else {
            null
        }

        val update = runCatching {
            setupTracker.run(
                symbol = ChainSetupScope.trackerKey(underlying),
                segment = segment,
                nowMillis = nowMillis,
                spot = spot,
                dayHigh = dayHigh,
                dayLow = dayLow,
                dayOpen = day?.open,
                proposals = if (blackout == null) {
                    ChainTierProposals.proposeAll(score = score, segment = segment, nowMillis = nowMillis)
                } else {
                    emptyMap()
                }
            )
        }.getOrNull() ?: return 0

        for (event in update.events) {
            val (title, body) = describe(event) ?: continue
            runCatching {
                notificationManager.notifyDataDash(
                    title = title,
                    body = body,
                    tierName = event.setup.tier.name,
                    chainScoreAbs = event.setup.compositeScore?.let { kotlin.math.abs(it) }
                )
            }
        }
        return update.events.size
    }

    /**
     * Persisted chain reads that are still recent enough to reason from, keyed by underlying.
     *
     * The score table is never pruned — [OptionScoreService.prune] only drops risk-reversal
     * samples — so reading it whole hands back every underlying ever scored, including Friday's
     * rows on Monday morning. That matters more than it used to: these scores now arm the five
     * Data Dash tiers, so an unfiltered read would propose setups off day-old walls and a day-old
     * spot, and fire a notification for each one.
     *
     * [OptionScoreService.StoredScore.isStale] already defines the cutoff — four scan cycles,
     * twenty minutes — and its own KDoc promises "a stale reading cannot pass for a live one".
     * This is the call that keeps that promise.
     */
    private suspend fun freshStoredScores(nowMillis: Long): Map<String, CompositeScore> =
        runCatching { freshOnly(optionScoreService.scores.first(), nowMillis) }
            .getOrDefault(emptyMap())

    /**
     * The chain score for a scanned symbol, matched by its option-chain underlying.
     *
     * A symbol and its underlying are usually the same string, but not always — an index trades as
     * "NIFTY 50" and scores as "NIFTY" — so resolve rather than look up the raw symbol. A symbol
     * with no chain, or one whose chain was not in this cycle's budget, simply has no score, and the
     * setup is still tracked without one.
     */
    private fun scoreFor(symbol: String, scores: Map<String, CompositeScore>): CompositeScore? {
        if (scores.isEmpty()) return null
        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(symbol) ?: return null
        return scores[underlying]
    }

    /**
     * The freshest candle across the scanned timeframes.
     *
     * The shortest timeframe usually holds it, but not always: a symbol may have no 5-minute history
     * yet while its hourly series is populated, so the newest bar is taken by timestamp rather than
     * by assuming which series leads.
     */
    private fun latestCandle(candles: Map<Timeframe, List<Candle>>): Candle? =
        SCAN_TIMEFRAMES.mapNotNull { candles[it]?.lastOrNull() }
            .maxByOrNull { it.timestamp.toEpochMilli() }

    /** A tracker event as a notification, or null for events not worth interrupting the user. */
    private fun describe(event: SetupTracker.Event): Pair<String, String>? {
        val setup = event.setup
        val displaySym = ChainSetupScope.displaySymbol(setup.symbol)
        val head = "$displaySym · ${setup.title}"
        return when (event) {
            is SetupTracker.Event.Armed -> head to buildString {
                append("Trigger ${fmt(setup.trigger)} · SL ${fmt(setup.initialStop)}")
                append("\nT1 ${fmt(setup.target1)} · T2 ${fmt(setup.target2)} · T3 ${fmt(setup.target3)}")
                append("\nValid ${event.validity}")
                setup.compositeScore?.let { score ->
                    append("\nChain $score")
                    // Say which way the chain leans relative to this trade rather than just the
                    // number: "+62" means nothing to a reader holding a short.
                    when (SetupProposals.chainAgreement(score, setup.direction)) {
                        true -> append(" — agrees")
                        false -> append(" — disagrees")
                        null -> append(" — neutral")
                    }
                }
            }

            is SetupTracker.Event.Triggered ->
                "$head triggered" to "In at ${fmt(setup.trigger)} · SL ${fmt(setup.stop)}"

            is SetupTracker.Event.TargetBooked ->
                "$head: T${event.target} hit" to
                    "Booked at ${fmt(event.price)} (${rMultiple(event.r)}) · stop now ${fmt(setup.stop)}"

            is SetupTracker.Event.StopToCost ->
                "$head: SL moved to cost" to
                    "Stop moved cost-to-cost (${fmt(setup.trigger)}) after 50% move (${rMultiple(event.mfe)})"

            is SetupTracker.Event.OpposingSignal ->
                "$head: opposite signal" to
                    "The bias has flipped while the trade is open. Levels are unchanged."

            // Expired, cancelled and invalidated setups never became trades. They belong in the
            // journal, not in a notification that interrupts the user to report nothing happening.
            is SetupTracker.Event.Closed ->
                if (setup.status.isTriggered) "$head closed" to event.headline else null
        }
    }

    private fun rMultiple(r: Double): String = String.format(Locale.US, "%+.2fR", r)

    /**
     * True the first time a signal id is seen. The engine already deduplicates within its bar
     * window; this stops a *notification* repeating when a still-valid setup is re-emitted by a
     * later scan of the same bar.
     */
    private fun markNotified(signal: PatternSignal): Boolean {
        if (!notified.add(signal.id)) return false
        while (notified.size > MAX_NOTIFIED_IDS) {
            val oldest = notified.firstOrNull() ?: break
            notified.remove(oldest)
        }
        return true
    }

    private fun titleFor(signal: PatternSignal): String {
        val side = if (signal.side == TradeSide.LONG) "BUY" else "SELL"
        return "${signal.symbol} $side · ${signal.patternType.shortLabel} (${signal.timeframe.label})"
    }

    private fun bodyFor(signal: PatternSignal): String {
        val risk = abs(signal.entryPrice - signal.stopLoss)
        val r = { target: Double -> if (risk > 0.0) abs(target - signal.entryPrice) / risk else 0.0 }
        return buildString {
            append("Entry ${fmt(signal.entryPrice)} · SL ${fmt(signal.stopLoss)} (${fmt(risk)} pts)")
            append("\nT1 ${fmt(signal.target1)} (${rr(r(signal.target1))})")
            append(" · T2 ${fmt(signal.target2)} (${rr(r(signal.target2))})")
            if (signal.target3 != signal.target2) {
                append(" · T3 ${fmt(signal.target3)} (${rr(r(signal.target3))})")
            }
            append("\nConfidence ${signal.confidenceScore}")
            signal.reasons.firstOrNull()?.let { append(" · ").append(it) }
        }
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%,.2f", value)

    private fun rr(multiple: Double): String = String.format(Locale.US, "1:%.1f", multiple)

    companion object {
        /**
         * Timeframes evaluated per symbol. Kept short on purpose: each one is a full detector pass
         * over the symbol's closed history, and the detectors themselves decide which timeframes
         * they support, so adding more here mostly adds work that is immediately discarded.
         */
        val SCAN_TIMEFRAMES: List<Timeframe> = listOf(
            Timeframe.M5,
            Timeframe.M15,
            Timeframe.M30,
            Timeframe.H1
        )

        private const val MAX_NOTIFIED_IDS = 500
        private const val MIN_ACTIVE_WINDOW_MILLIS = 30L * 60_000L
        private const val SWING_ACTIVE_WINDOW_MILLIS = 36L * 60L * 60_000L

        /**
         * Merges signals emitted on this pass with still-fresh stored signals from the same
         * session so signals already saved by the real-time listener (or deduplicated by
         * PatternSignalEngine on consecutive runs) continue feeding SetupTracker's streak rules.
         */
        internal fun mergeActiveSignals(
            freshlyEmitted: List<PatternSignal>,
            stored: List<PatternSignal>,
            segment: MarketSegment,
            nowMillis: Long
        ): List<PatternSignal> {
            val zone = SessionCalendar.zoneFor(segment)
            val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
            val freshStored = stored.filter { sig ->
                val age = nowMillis - sig.signalTimestampMillis
                if (age < 0L || age > activeWindowMillis(sig.timeframe)) return@filter false
                if (!sig.timeframe.isIntraday) return@filter true
                val sigDate = Instant.ofEpochMilli(sig.signalTimestampMillis).atZone(zone).toLocalDate()
                sigDate == today
            }
            return (freshlyEmitted + freshStored)
                .sortedByDescending { it.signalTimestampMillis }
                .distinctBy { Triple(it.timeframe, it.patternType, it.side) }
        }

        /**
         * The chain reads in [scores] still recent enough to act on, keyed by underlying.
         *
         * Split out from [freshStoredScores] so the cutoff can be tested without a database: the
         * rule is the whole point, and getting it wrong is silent — a dropped row simply means no
         * setup, and a kept one means a setup armed off prices that have moved on.
         */
        internal fun freshOnly(
            scores: List<OptionScoreService.StoredScore>,
            nowMillis: Long
        ): Map<String, CompositeScore> = scores
            .filterNot { it.isStale(nowMillis) }
            .associate { it.underlying to it.chainRead() }

        /**
         * Returns true whenever any Indian option-chain exchange (NSE, BSE, or MCX) is in its
         * regular trading session. Closed exchanges are filtered out per underlying inside
         * [OptionScoreService.refreshCycle].
         */
        internal fun shouldRefreshIndianOptionChains(openSegments: Set<MarketSegment>): Boolean =
            MarketSegment.NSE in openSegments ||
                MarketSegment.BSE in openSegments ||
                MarketSegment.MCX in openSegments

        internal fun activeWindowMillis(timeframe: Timeframe): Long =
            if (timeframe.isIntraday) {
                maxOf(timeframe.durationMillis * 3L, MIN_ACTIVE_WINDOW_MILLIS)
            } else {
                SWING_ACTIVE_WINDOW_MILLIS
            }
    }
}
