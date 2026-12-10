package com.example.domain.alerts

import com.example.domain.depth.DepthCapability
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.pattern.PatternType
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.math.BigDecimal

/**
 * Comparison and crossover operators supported by declarative [AlertCondition] rules.
 */
enum class Op(val symbol: String, val label: String) {
    GT(">", "Greater than"),
    GTE(">=", "Greater or equal"),
    LT("<", "Less than"),
    LTE("<=", "Less or equal"),
    CROSSES_ABOVE("↗", "Crosses above"),
    CROSSES_BELOW("↘", "Crosses below")
}

/**
 * Crossover direction for [AlertCondition.IndicatorCross] and [AlertCondition.PriceCross].
 */
enum class CrossDirection(val label: String) {
    ABOVE("Crosses Above"),
    BELOW("Crosses Below")
}

/**
 * Built-in technical indicators evaluable declaratively on closed OHLCV candles without an
 * external scripting engine.
 */
enum class IndicatorType(
    val label: String,
    val defaultPeriod: Int,
    val usesPeriod: Boolean = true,
    val requiresRealDelta: Boolean = false
) {
    CLOSE("Close", 1, usesPeriod = false),
    OPEN("Open", 1, usesPeriod = false),
    HIGH("High", 1, usesPeriod = false),
    LOW("Low", 1, usesPeriod = false),
    VOLUME("Volume", 1, usesPeriod = false),
    SMA("SMA", 20, usesPeriod = true),
    EMA("EMA", 9, usesPeriod = true),
    RSI("RSI", 14, usesPeriod = true),
    MACD("MACD", 12, usesPeriod = false),
    MACD_SIGNAL("MACD Signal", 9, usesPeriod = false),
    ATR("ATR", 14, usesPeriod = true),
    VWAP("VWAP", 1, usesPeriod = false),
    DELTA("Bar Delta", 1, usesPeriod = false, requiresRealDelta = true)
}

/**
 * Reference to a technical indicator series with an optional lookback period.
 */
data class IndicatorRef(
    val type: IndicatorType,
    val period: Int = type.defaultPeriod
) {
    fun displayName(): String = if (type.usesPeriod) "${type.name}($period)" else type.name
}

/**
 * Declarative alert/scanner condition hierarchy (Lipi-inspired, evaluated purely in Kotlin).
 */
sealed class AlertCondition {
    data class IndicatorCross(
        val ind1: IndicatorRef,
        val ind2: IndicatorRef,
        val direction: CrossDirection = CrossDirection.ABOVE
    ) : AlertCondition()

    data class IndicatorThreshold(
        val ind: IndicatorRef,
        val op: Op,
        val value: BigDecimal
    ) : AlertCondition()

    /**
     * Triggers on per-bar exchange orderflow delta. Strictly gated to segments with real delta
     * (Crypto via Binance `@trade` or segments upgraded to L2/L3 depth).
     */
    data class DeltaThreshold(
        val op: Op,
        val value: BigDecimal
    ) : AlertCondition()

    data class PriceCross(
        val level: BigDecimal,
        val direction: CrossDirection = CrossDirection.ABOVE
    ) : AlertCondition()

    data class PatternDetected(
        val patternType: PatternType
    ) : AlertCondition()

    /**
     * The closed candle's body reaches the proximal line of a demand or supply zone scoring at
     * least [minScore] out of 7 before this touch, tested at most once before. Real exchange
     * history only.
     */
    data class ZoneEntry(
        val side: ZoneEntrySide = ZoneEntrySide.ANY,
        val minScore: Double = 5.0
    ) : AlertCondition()

    /**
     * Simple declarative expression DSL supporting `AND` / `OR` clauses of indicator or price
     * comparisons, e.g. `RSI(14) > 70 AND CLOSE > EMA(20)` or `EMA(9) CROSSES_ABOVE EMA(21)`.
     */
    data class Custom(
        val expression: String
    ) : AlertCondition()

    /** True if evaluating this condition requires genuine exchange-attributed orderflow delta. */
    val requiresRealDelta: Boolean
        get() = when (this) {
            is DeltaThreshold -> true
            is IndicatorCross -> ind1.type.requiresRealDelta || ind2.type.requiresRealDelta
            is IndicatorThreshold -> ind.type.requiresRealDelta
            is Custom -> Regex("\\bDELTA\\b", RegexOption.IGNORE_CASE).containsMatchIn(expression)
            is PriceCross, is PatternDetected, is ZoneEntry -> false
        }

    fun describe(): String = when (this) {
        is IndicatorCross -> "${ind1.displayName()} ${direction.label} ${ind2.displayName()}"
        is IndicatorThreshold -> "${ind.displayName()} ${op.symbol} ${value.stripTrailingZeros().toPlainString()}"
        is DeltaThreshold -> "Delta ${op.symbol} ${value.stripTrailingZeros().toPlainString()}"
        is PriceCross -> "Price ${direction.label} ${level.stripTrailingZeros().toPlainString()}"
        is PatternDetected -> "Pattern: ${patternType.displayName}"
        is ZoneEntry -> "Price enters ${side.label} zone (score ≥ ${minScore.toBigDecimal().stripTrailingZeros().toPlainString()}/7)"
        is Custom -> expression.trim()
    }
}

/** Which zones a [AlertCondition.ZoneEntry] alert watches. */
enum class ZoneEntrySide(val label: String) {
    DEMAND("demand"),
    SUPPLY("supply"),
    ANY("a D/S")
}

/**
 * Action executed when an [AlertRule] triggers on a closed candle.
 */
sealed class AlertAction {
    data class InAppNotification(val title: String = "") : AlertAction()

    /**
     * Config-only HTTP POST webhook targeting OpenAlgo-compatible receivers.
     * The user supplies [url] at runtime — never embed URLs or API keys in source code.
     */
    data class Webhook(
        val url: String,
        val strategyName: String,
        val actionSide: String = "BUY",
        val product: String = "MIS",
        val quantity: Int = 1
    ) : AlertAction()

    data class EmitSignal(val suggestedSide: OrderSide = OrderSide.BUY) : AlertAction()
}

/**
 * Instrument universe targeted by an [AlertRule].
 */
sealed class ScanScope {
    data class SpecificInstruments(val symbols: Set<String>) : ScanScope()
    data object Watchlist : ScanScope()
    data object All : ScanScope()

    fun label(): String = when (this) {
        is SpecificInstruments -> if (symbols.isEmpty()) "Specific (none)" else symbols.sorted().joinToString(", ")
        Watchlist -> "Watchlist"
        All -> "All Instruments"
    }
}

/**
 * User-configured declarative alert and scanner rule.
 */
data class AlertRule(
    val id: String,
    val name: String,
    val condition: AlertCondition,
    val actions: List<AlertAction>,
    val scanScope: ScanScope,
    val isEnabled: Boolean,
    val timeframe: Timeframe = Timeframe.M5,
    val createdAtMillis: Long = 0L
)

/**
 * Multi-feed safety gate status evaluated before scanning any segment.
 */
enum class ScannerFeedGateStatus {
    /** Live or active simulated feed eligible for scanning. */
    ELIGIBLE,

    /** Segment feed is disconnected/suspended (`FEED_LOST`) — scanning MUST be skipped. */
    FEED_LOST,

    /** Segment feed is delayed (`DELAYED`) — scanning MUST be skipped per safety gate. */
    DELAYED
}

/**
 * Immutable evaluation inputs for running an [AlertCondition] on a closed candle series.
 */
data class AlertEvaluationContext(
    val symbol: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val closedCandles: List<Candle>,
    val depthCapability: DepthCapability = DepthCapability.NONE,
    val hasRealDelta: Boolean = false,
    val detectedPatterns: Set<PatternType> = emptySet(),
    /** Whether [closedCandles] are real exchange history (zone alerts need it). */
    val hasRealHistory: Boolean = true
)

/**
 * Result of evaluating one [AlertCondition] against an [AlertEvaluationContext].
 */
data class AlertEvaluationResult(
    val triggered: Boolean,
    val conditionSnapshot: String,
    val suggestedSide: OrderSide = OrderSide.BUY,
    val blockedReason: String? = null
)

/**
 * Triggered alert event persisted chronologically in Room (`AlertEventEntity`) and surfaced in
 * the Scanner tab and Alert History feed.
 */
data class AlertEvent(
    val id: String,
    val ruleId: String,
    val ruleName: String,
    val symbol: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val triggeredPrice: BigDecimal,
    val suggestedSide: OrderSide,
    val conditionSnapshot: String,
    val triggeredAtMillis: Long,
    val webhookStatus: String? = null
)

/**
 * OpenAlgo-compatible JSON webhook payload dispatched on HTTP POST.
 */
@Serializable
data class OpenAlgoWebhookPayload(
    val strategy: String,
    val symbol: String,
    val action: String,
    val exchange: String,
    val product: String,
    val quantity: Int
)

/**
 * Outbound HTTP POST dispatcher contract for OpenAlgo-style webhooks.
 */
interface AlertWebhookDispatcher {
    suspend fun dispatch(url: String, payload: OpenAlgoWebhookPayload): Result<Int>
}

/**
 * Persistent store contract for declarative [AlertRule]s and chronological [AlertEvent] history.
 */
interface AlertRepository {
    val rules: Flow<List<AlertRule>>
    val events: Flow<List<AlertEvent>>

    suspend fun saveRule(rule: AlertRule)
    suspend fun setRuleEnabled(ruleId: String, enabled: Boolean)
    suspend fun deleteRule(ruleId: String)
    suspend fun recordEvent(event: AlertEvent)
    suspend fun clearHistory()
}
