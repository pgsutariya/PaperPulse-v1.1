package com.example.domain.alerts

import com.example.domain.depth.DepthCapability
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.PatternType
import com.example.domain.signal.Candle
import com.example.domain.signal.RsiScannerFilter
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin background scanner engine executing enabled [AlertRule]s against completed candles.
 *
 * Safety invariants:
 * 1. Multi-feed safety gate: segments whose [ScannerFeedGateStatus] is [ScannerFeedGateStatus.FEED_LOST]
 *    or [ScannerFeedGateStatus.DELAYED] are NEVER scanned.
 * 2. Real-delta gate: delta-based rules are skipped unless the segment genuinely supports real delta.
 * 3. Deduplication: each `(ruleId, symbol, timeframe, closedBarTimestampMillis)` triggers at most once.
 * 4. Advisory-only: never submits or mutates PaperPulse paper-trading orders directly.
 */
class AlertScannerEngine(
    private val feedGateProvider: (MarketSegment) -> ScannerFeedGateStatus,
    private val depthCapabilityProvider: (MarketSegment) -> DepthCapability,
    private val hasRealDeltaProvider: (MarketSegment) -> Boolean,
    private val patternLookup: (symbol: String, timeframe: Timeframe) -> Set<PatternType> = { _, _ -> emptySet() },
    private val realHistoryLookup: (symbol: String, timeframe: Timeframe) -> Boolean = { _, _ -> true },
    private val webhookDispatcher: AlertWebhookDispatcher? = null,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
    private val rsiFilterConfigProvider: () -> RsiScannerFilterConfig = { RsiScannerFilterConfig() }
) {
    private val triggeredKeys = ConcurrentHashMap.newKeySet<String>()

    private val _lastSkippedReason = MutableStateFlow<String?>(null)
    val lastSkippedReason: StateFlow<String?> = _lastSkippedReason.asStateFlow()

    private val _rsiFilteredCount = MutableStateFlow(0)
    val rsiFilteredCount: StateFlow<Int> = _rsiFilteredCount.asStateFlow()

    fun resetRsiFilteredCount() {
        _rsiFilteredCount.value = 0
    }

    /**
     * Evaluates all enabled [rules] applicable to ([symbol], [segment], [timeframe]) on strictly
     * closed [closedCandles] and returns newly triggered [AlertEvent]s.
     */
    suspend fun evaluateClosedCandle(
        symbol: String,
        segment: MarketSegment,
        timeframe: Timeframe,
        closedCandles: List<Candle>,
        rules: List<AlertRule>,
        watchlistSymbols: Set<String>
    ): List<AlertEvent> {
        if (closedCandles.isEmpty() || rules.isEmpty()) return emptyList()

        val gateStatus = feedGateProvider(segment)
        if (gateStatus != ScannerFeedGateStatus.ELIGIBLE) {
            _lastSkippedReason.value =
                "Scanner paused on ${segment.label}: feed is ${gateStatus.name.replace('_', ' ')}."
            return emptyList()
        }

        // The gate message is sticky otherwise: once any segment reported FEED_LOST/DELAYED the
        // "Scanner paused" banner stayed on screen for the rest of the session even though
        // scanning had resumed.
        if (_lastSkippedReason.value != null) {
            _lastSkippedReason.value = null
        }

        val canonicalSymbol = symbol.trim().uppercase(Locale.US)
        val canonicalWatchlist = watchlistSymbols.map { it.trim().uppercase(Locale.US) }.toSet()

        // Optional RSI overbought/oversold filter with bypass options (bypassAll, symbol bypass, explicit RSI rules).
        val rsiConfig = rsiFilterConfigProvider().sanitized()
        val symbolBypassed = rsiConfig.bypassAll || canonicalSymbol in rsiConfig.bypassSymbols
        var candidateRules = rules
        if (rsiConfig.enabled && !symbolBypassed) {
            val rsiEval = RsiScannerFilter.evaluate(closedCandles.map { it.close }, rsiConfig)
            if (!rsiEval.passes) {
                val eligibleForTf = rules.filter {
                    it.isEnabled && it.timeframe == timeframe && matchesScope(it.scanScope, canonicalSymbol, canonicalWatchlist)
                }
                val bypassedRules = if (rsiConfig.bypassExplicitRsiRules) {
                    eligibleForTf.filter { conditionReferencesRsi(it.condition) }
                } else {
                    emptyList()
                }
                if (eligibleForTf.size > bypassedRules.size) {
                    _rsiFilteredCount.value = _rsiFilteredCount.value + 1
                }
                if (bypassedRules.isEmpty()) {
                    return emptyList()
                }
                candidateRules = bypassedRules
            }
        }

        val latestCandle = closedCandles.last()
        val barTs = latestCandle.timestamp.toEpochMilli()
        val triggeredPrice = BigDecimal.valueOf(latestCandle.close).setScale(2, RoundingMode.HALF_UP)

        val context = AlertEvaluationContext(
            symbol = canonicalSymbol,
            segment = segment,
            timeframe = timeframe,
            closedCandles = closedCandles,
            depthCapability = depthCapabilityProvider(segment),
            hasRealDelta = hasRealDeltaProvider(segment),
            detectedPatterns = patternLookup(canonicalSymbol, timeframe),
            hasRealHistory = realHistoryLookup(symbol, timeframe)
        )

        val triggeredEvents = mutableListOf<AlertEvent>()

        for (rule in candidateRules) {
            if (!rule.isEnabled) continue
            if (rule.timeframe != timeframe) continue
            if (!matchesScope(rule.scanScope, canonicalSymbol, canonicalWatchlist)) continue

            val dedupKey = "${rule.id}|$canonicalSymbol|${timeframe.name}|$barTs"
            if (dedupKey in triggeredKeys) continue

            val result = AlertConditionEvaluator.evaluate(rule.condition, context)
            if (!result.triggered) continue

            triggeredKeys.add(dedupKey)
            trimDedupCache()

            val emitAction = rule.actions.filterIsInstance<AlertAction.EmitSignal>().firstOrNull()
            val side = emitAction?.suggestedSide ?: result.suggestedSide

            val webhookStatus = dispatchWebhooks(
                actions = rule.actions,
                symbol = canonicalSymbol,
                segment = segment,
                defaultAction = side.name
            )

            triggeredEvents += AlertEvent(
                id = UUID.randomUUID().toString(),
                ruleId = rule.id,
                ruleName = rule.name,
                symbol = canonicalSymbol,
                segment = segment,
                timeframe = timeframe,
                triggeredPrice = triggeredPrice,
                suggestedSide = side,
                conditionSnapshot = result.conditionSnapshot,
                triggeredAtMillis = nowMillisProvider(),
                webhookStatus = webhookStatus
            )
        }

        return triggeredEvents
    }

    private suspend fun dispatchWebhooks(
        actions: List<AlertAction>,
        symbol: String,
        segment: MarketSegment,
        defaultAction: String
    ): String? {
        val webhooks = actions.filterIsInstance<AlertAction.Webhook>()
        if (webhooks.isEmpty()) return null
        val dispatcher = webhookDispatcher ?: return "Webhook skipped (no dispatcher)"

        val statuses = mutableListOf<String>()
        for (hook in webhooks) {
            val url = hook.url.trim()
            if (!isValidWebhookUrl(url)) {
                statuses += "Invalid webhook URL"
                continue
            }
            val payload = OpenAlgoWebhookPayload(
                strategy = hook.strategyName.ifBlank { "PaperPulse" },
                symbol = symbol,
                action = hook.actionSide.ifBlank { defaultAction }.uppercase(Locale.US),
                exchange = mapExchangeForOpenAlgo(segment),
                product = hook.product.ifBlank { "MIS" }.uppercase(Locale.US),
                quantity = hook.quantity.coerceAtLeast(1)
            )
            val res = dispatcher.dispatch(url, payload)
            statuses += res.fold(
                onSuccess = { code -> "POST HTTP $code" },
                onFailure = { err -> "POST failed: ${err.message ?: "error"}" }
            )
        }
        return statuses.joinToString("; ")
    }

    private fun matchesScope(
        scope: ScanScope,
        canonicalSymbol: String,
        canonicalWatchlist: Set<String>
    ): Boolean = when (scope) {
        is ScanScope.SpecificInstruments ->
            scope.symbols.any { it.trim().uppercase(Locale.US) == canonicalSymbol }
        ScanScope.Watchlist -> canonicalSymbol in canonicalWatchlist
        ScanScope.All -> true
    }

    private fun conditionReferencesRsi(condition: AlertCondition): Boolean = when (condition) {
        is AlertCondition.IndicatorThreshold -> condition.ind.type == IndicatorType.RSI
        is AlertCondition.IndicatorCross ->
            condition.ind1.type == IndicatorType.RSI || condition.ind2.type == IndicatorType.RSI
        is AlertCondition.Custom -> condition.expression.contains("RSI", ignoreCase = true)
        else -> false
    }

    private fun trimDedupCache() {
        if (triggeredKeys.size > MAX_DEDUP_KEYS) {
            val iterator = triggeredKeys.iterator()
            var removed = 0
            while (iterator.hasNext() && removed < MAX_DEDUP_KEYS / 2) {
                iterator.next()
                iterator.remove()
                removed++
            }
        }
    }

    companion object {
        private const val MAX_DEDUP_KEYS = 2_000

        /** Strictly permits only explicit `http://` or `https://` user-configured webhook URLs. */
        fun isValidWebhookUrl(url: String): Boolean {
            val trimmed = url.trim()
            return (trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true)) &&
                trimmed.length > 10 &&
                !trimmed.contains(' ')
        }

        fun mapExchangeForOpenAlgo(segment: MarketSegment): String = when (segment) {
            MarketSegment.NSE -> "NSE"
            MarketSegment.BSE -> "BSE"
            MarketSegment.MCX -> "MCX"
            MarketSegment.CRYPTO -> "CRYPTO"
            MarketSegment.US_STOCK -> "NASDAQ"
            MarketSegment.FOREX -> "FOREX"
        }
    }
}
