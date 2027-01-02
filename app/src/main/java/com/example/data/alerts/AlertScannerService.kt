package com.example.data.alerts

import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.notifications.TradeNotificationManager
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.MarketDataRepository
import com.example.data.signal.CandleAggregator
import com.example.domain.alerts.AlertAction
import com.example.domain.alerts.AlertEvent
import com.example.domain.alerts.AlertRepository
import com.example.domain.alerts.AlertRule
import com.example.domain.alerts.AlertScannerEngine
import com.example.domain.alerts.AlertWebhookDispatcher
import com.example.domain.alerts.ScannerFeedGateStatus
import com.example.domain.depth.MarketDepthRepository
import com.example.domain.model.MarketSegment
import com.example.domain.orderflow.OrderflowTapeRepository
import com.example.domain.pattern.PatternType
import com.example.domain.signal.MtfConfluenceEvaluator
import com.example.domain.signal.MtfConfluenceStatus
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-scoped background coroutine service executing enabled [AlertRule]s against
 * completed candles from [CandleAggregator.completedCandles].
 *
 * Respects the multi-feed safety gate (`FEED_LOST` and `DELAYED` segments are never scanned)
 * and persists every triggered [AlertEvent] to Room via [AlertRepository].
 */
@Singleton
class AlertScannerService @Inject constructor(
    private val candleAggregator: CandleAggregator,
    private val marketDataRepository: MarketDataRepository,
    private val marketDepthRepository: MarketDepthRepository,
    private val orderflowTapeRepository: OrderflowTapeRepository,
    private val patternSignalService: PatternSignalService,
    private val alertRepository: AlertRepository,
    private val webhookDispatcher: AlertWebhookDispatcher,
    private val notificationManager: TradeNotificationManager,
    private val appScope: CoroutineScope
) {
    private val latestRules = MutableStateFlow<List<AlertRule>>(emptyList())
    private val latestPatternsByKey = MutableStateFlow<Map<String, Set<PatternType>>>(emptyMap())
    private val _recentScanHits = MutableStateFlow<List<AlertEvent>>(emptyList())
    private val _rsiFilterConfig = MutableStateFlow(RsiScannerFilterConfig())
    private val _strictMtfConfluence = MutableStateFlow(false)

    val rules: Flow<List<AlertRule>> = alertRepository.rules
    val events: Flow<List<AlertEvent>> = alertRepository.events
    val recentScanHits: StateFlow<List<AlertEvent>> = _recentScanHits.asStateFlow()
    val rsiFilterConfig: StateFlow<RsiScannerFilterConfig> = _rsiFilterConfig.asStateFlow()

    private val engine = AlertScannerEngine(
        feedGateProvider = ::resolveFeedGateStatus,
        depthCapabilityProvider = { segment -> marketDepthRepository.capabilityFor(segment) },
        hasRealDeltaProvider = { segment ->
            orderflowTapeRepository.hasTickFeed(segment) ||
                marketDepthRepository.capabilityFor(segment).supportsDom
        },
        patternLookup = { sym, tf ->
            latestPatternsByKey.value["${sym.uppercase(Locale.US)}|${tf.name}"].orEmpty()
        },
        realHistoryLookup = { sym, tf -> candleAggregator.hasRealHistory(sym, tf) },
        webhookDispatcher = webhookDispatcher,
        rsiFilterConfigProvider = { _rsiFilterConfig.value }
    )

    val lastSkippedReason: StateFlow<String?> = engine.lastSkippedReason
    val rsiFilteredCount: StateFlow<Int> = engine.rsiFilteredCount

    fun updateRsiFilterConfig(config: RsiScannerFilterConfig) {
        _rsiFilterConfig.value = config.sanitized()
        if (!config.enabled) {
            engine.resetRsiFilteredCount()
        }
    }

    fun updateStrictMtfConfluence(enabled: Boolean) {
        _strictMtfConfluence.value = enabled
    }

    init {
        appScope.launch(Dispatchers.Default) {
            alertRepository.rules.collect { latestRules.value = it }
        }
        appScope.launch(Dispatchers.Default) {
            patternSignalService.signals.collect { signals ->
                val grouped = signals.groupBy { "${it.symbol.uppercase(Locale.US)}|${it.timeframe.name}" }
                    .mapValues { (_, list) -> list.map { it.patternType }.toSet() }
                latestPatternsByKey.value = grouped
            }
        }
        appScope.launch(Dispatchers.Default) {
            candleAggregator.completedCandles.collect { completed ->
                val activeRules = latestRules.value
                if (activeRules.none { it.isEnabled && it.timeframe == completed.timeframe }) {
                    return@collect
                }
                val closed = candleAggregator
                    .getCandles(completed.symbol, includeInProgress = false)[completed.timeframe]
                    .orEmpty()
                if (closed.isEmpty()) return@collect
                val segment = candleAggregator.segmentOf(completed.symbol) ?: MarketSegment.NSE
                val watchlistSymbols = runCatching {
                    marketDataRepository.instruments.first().map { it.symbol }.toSet()
                }.getOrDefault(emptySet())

                val hits = runCatching {
                    engine.evaluateClosedCandle(
                        symbol = completed.symbol,
                        segment = segment,
                        timeframe = completed.timeframe,
                        closedCandles = closed,
                        rules = activeRules,
                        watchlistSymbols = watchlistSymbols
                    )
                }.onFailure { err ->
                    android.util.Log.w(
                        "AlertScannerService",
                        "Skipped alert scan ${completed.symbol}/${completed.timeframe}: ${err.message}",
                        err
                    )
                }.getOrDefault(emptyList())
                if (hits.isNotEmpty()) {
                    runCatching { persistAndSurface(hits) }
                        .onFailure { err ->
                            android.util.Log.w("AlertScannerService", "Failed to persist alert hits: ${err.message}", err)
                        }
                }
            }
        }
    }

    /**
     * No-op confirmation hook: construction already wired the rule, pattern and closed-candle
     * subscriptions. Called from [com.example.PaperPulseApplication] so alert rules are scanned
     * for the whole process lifetime instead of only after the Signals screen has been opened.
     */
    fun ensureStarted(): Boolean = true

    /**
     * Runs an on-demand sweep of all enabled [AlertRule]s across all currently known instruments'
     * closed candles, strictly honoring the multi-feed safety gate (`FEED_LOST`/`DELAYED`).
     */
    suspend fun scanAllNow(): Int {
        engine.resetRsiFilteredCount()
        val activeRules = alertRepository.rules.first().filter { it.isEnabled }
        if (activeRules.isEmpty()) return 0

        val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
        val watchlistSymbols = instruments.map { it.symbol }.toSet()
        val activeTimeframes = activeRules.map { it.timeframe }.toSet()
        var totalHits = 0

        for (instrument in instruments) {
            val allFrames = candleAggregator.getCandles(instrument.symbol, includeInProgress = false)
            for (tf in activeTimeframes) {
                val closed = allFrames[tf].orEmpty()
                if (closed.isEmpty()) continue
                val hits = engine.evaluateClosedCandle(
                    symbol = instrument.symbol,
                    segment = instrument.segment,
                    timeframe = tf,
                    closedCandles = closed,
                    rules = activeRules,
                    watchlistSymbols = watchlistSymbols
                )
                if (hits.isNotEmpty()) {
                    persistAndSurface(hits)
                    totalHits += hits.size
                }
            }
        }
        return totalHits
    }

    fun resolveFeedGateStatus(segment: MarketSegment): ScannerFeedGateStatus {
        val status = marketDataRepository.segmentStatuses.value[segment]
            ?: return ScannerFeedGateStatus.ELIGIBLE
        return when (status.badge) {
            SegmentBadgeMode.SUSPENDED -> ScannerFeedGateStatus.FEED_LOST
            SegmentBadgeMode.DELAYED -> ScannerFeedGateStatus.DELAYED
            SegmentBadgeMode.LIVE, SegmentBadgeMode.SIMULATED -> ScannerFeedGateStatus.ELIGIBLE
        }
    }

    fun segmentGateSnapshot(): Map<MarketSegment, ScannerFeedGateStatus> =
        MarketSegment.entries.associateWith(::resolveFeedGateStatus)

    fun segmentSupportsRealDelta(segment: MarketSegment): Boolean =
        orderflowTapeRepository.hasTickFeed(segment) ||
            marketDepthRepository.capabilityFor(segment).supportsDom

    suspend fun saveRule(rule: AlertRule) = alertRepository.saveRule(rule)

    suspend fun setRuleEnabled(ruleId: String, enabled: Boolean) =
        alertRepository.setRuleEnabled(ruleId, enabled)

    suspend fun deleteRule(ruleId: String) = alertRepository.deleteRule(ruleId)

    suspend fun clearHistory() {
        alertRepository.clearHistory()
        _recentScanHits.value = emptyList()
    }

    private suspend fun persistAndSurface(hits: List<AlertEvent>) {
        if (hits.isEmpty()) return
        val filteredHits = if (_strictMtfConfluence.value) {
            hits.filter { hit ->
                val candlesByTf = candleAggregator.getCandles(hit.symbol, includeInProgress = false)
                val res = MtfConfluenceEvaluator.evaluateForSymbol(
                    directionIsLong = hit.suggestedSide == com.example.domain.model.OrderSide.BUY,
                    candlesByTimeframe = candlesByTf
                )
                res.status != MtfConfluenceStatus.COUNTER_TREND
            }
        } else {
            hits
        }
        if (filteredHits.isEmpty()) return
        val rulesById = latestRules.value.associateBy { it.id }
        filteredHits.forEach { hit ->
            alertRepository.recordEvent(hit)
            val rule = rulesById[hit.ruleId]
            val wantsNotification = rule == null ||
                rule.actions.any { it is AlertAction.InAppNotification || it is AlertAction.EmitSignal }
            if (wantsNotification) {
                runCatching {
                    notificationManager.notifyAlertScanner(
                        title = "Scanner Alert: ${hit.symbol} (${hit.ruleName})",
                        body = "${hit.timeframe.label} · ${hit.conditionSnapshot} @ ${hit.segment.currencySymbol}${hit.triggeredPrice.toPlainString()}"
                    )
                }
            }
        }
        _recentScanHits.value = (filteredHits + _recentScanHits.value).take(100)
    }
}
