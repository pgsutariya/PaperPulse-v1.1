package com.example.domain.alerts

import com.example.domain.model.OrderSide
import com.example.domain.pattern.PatternType
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.util.Locale

/**
 * Pure-Kotlin declarative evaluator for all [AlertCondition] variants including a safe,
 * dependency-free micro-DSL for [AlertCondition.Custom] expressions.
 *
 * Strictly enforces real-delta gating: any condition referencing orderflow delta returns
 * `triggered = false` with a clear `blockedReason` unless the segment provides genuine exchange
 * delta (`context.hasRealDelta || context.depthCapability.supportsDom`).
 */
object AlertConditionEvaluator {

    private val CLAUSE_REGEX = Regex(
        pattern = """^\s*([A-Za-z_]+(?:\(\d+\))?|-?\d+(?:\.\d+)?)\s*(CROSSES_ABOVE|CROSSES_BELOW|>=|<=|>|<)\s*([A-Za-z_]+(?:\(\d+\))?|-?\d+(?:\.\d+)?)\s*$""",
        option = RegexOption.IGNORE_CASE
    )

    private val INDICATOR_TOKEN_REGEX = Regex(
        pattern = """^([A-Za-z_]+)(?:\((\d+)\))?$""",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * Evaluates [condition] on the latest closed candles inside [context].
     */
    fun evaluate(condition: AlertCondition, context: AlertEvaluationContext): AlertEvaluationResult {
        val candles = context.closedCandles
        if (candles.isEmpty()) {
            return AlertEvaluationResult(
                triggered = false,
                conditionSnapshot = "No closed candles available",
                blockedReason = "No closed candles"
            )
        }

        if (condition.requiresRealDelta && !supportsRealDelta(context)) {
            return AlertEvaluationResult(
                triggered = false,
                conditionSnapshot = condition.describe(),
                blockedReason = "Delta alerts require a real delta feed (Crypto via Binance or upgraded L2/L3 depth)."
            )
        }

        return when (condition) {
            is AlertCondition.IndicatorCross -> evaluateIndicatorCross(condition, candles)
            is AlertCondition.IndicatorThreshold -> evaluateIndicatorThreshold(condition, candles)
            is AlertCondition.DeltaThreshold -> evaluateDeltaThreshold(condition, candles)
            is AlertCondition.PriceCross -> evaluatePriceCross(condition, candles)
            is AlertCondition.PatternDetected -> evaluatePattern(condition, context)
            is AlertCondition.ZoneEntry -> evaluateZoneEntry(condition, context)
            is AlertCondition.Custom -> evaluateCustomDsl(condition.expression, candles)
        }
    }

    /**
     * Returns `true` when [context] supports genuine exchange-attributed orderflow delta.
     */
    fun supportsRealDelta(context: AlertEvaluationContext): Boolean =
        context.hasRealDelta || context.depthCapability.supportsDom

    /**
     * Validates a [AlertCondition.Custom] DSL expression syntax without running it on candles.
     */
    fun validateCustomExpression(expression: String): Result<Unit> {
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Expression cannot be empty."))
        val orGroups = trimmed.split(Regex("""\s+OR\s+""", RegexOption.IGNORE_CASE))
        for (group in orGroups) {
            val andClauses = group.split(Regex("""\s+AND\s+""", RegexOption.IGNORE_CASE))
            for (clause in andClauses) {
                val match = CLAUSE_REGEX.matchEntire(clause)
                    ?: return Result.failure(
                        IllegalArgumentException("Invalid clause: \"$clause\". Example: RSI(14) > 70 AND CLOSE > EMA(20)")
                    )
                parseOperand(match.groupValues[1])
                    ?: return Result.failure(IllegalArgumentException("Unknown operand: ${match.groupValues[1]}"))
                parseOperand(match.groupValues[3])
                    ?: return Result.failure(IllegalArgumentException("Unknown operand: ${match.groupValues[3]}"))
            }
        }
        return Result.success(Unit)
    }

    private fun evaluateIndicatorCross(
        condition: AlertCondition.IndicatorCross,
        candles: List<Candle>
    ): AlertEvaluationResult {
        if (candles.size < 2) {
            return AlertEvaluationResult(false, "${condition.describe()} (need ≥2 bars)")
        }
        val s1 = computeSeries(condition.ind1, candles)
        val s2 = computeSeries(condition.ind2, candles)
        val n = candles.size
        val prev1 = s1[n - 2]
        val curr1 = s1[n - 1]
        val prev2 = s2[n - 2]
        val curr2 = s2[n - 1]
        if (prev1 == null || curr1 == null || prev2 == null || curr2 == null) {
            return AlertEvaluationResult(false, "${condition.describe()} (warming up)")
        }
        val crossed = when (condition.direction) {
            CrossDirection.ABOVE -> prev1 <= prev2 && curr1 > curr2
            CrossDirection.BELOW -> prev1 >= prev2 && curr1 < curr2
        }
        val side = if (condition.direction == CrossDirection.ABOVE) OrderSide.BUY else OrderSide.SELL
        val snapshot = "${condition.ind1.displayName()}=${fmt(curr1)} ${condition.direction.label} ${condition.ind2.displayName()}=${fmt(curr2)}"
        return AlertEvaluationResult(triggered = crossed, conditionSnapshot = snapshot, suggestedSide = side)
    }

    private fun evaluateIndicatorThreshold(
        condition: AlertCondition.IndicatorThreshold,
        candles: List<Candle>
    ): AlertEvaluationResult {
        val series = computeSeries(condition.ind, candles)
        val curr = series.lastOrNull() ?: return AlertEvaluationResult(false, "${condition.describe()} (warming up)")
        val prev = if (series.size >= 2) series[series.size - 2] else null
        val target = condition.value.toDouble()
        val matched = compare(prev, curr, condition.op, target)
        val side = inferSide(condition.op)
        val snapshot = "${condition.ind.displayName()}=${fmt(curr)} ${condition.op.symbol} ${fmt(target)}"
        return AlertEvaluationResult(triggered = matched, conditionSnapshot = snapshot, suggestedSide = side)
    }

    private fun evaluateDeltaThreshold(
        condition: AlertCondition.DeltaThreshold,
        candles: List<Candle>
    ): AlertEvaluationResult {
        val latest = candles.last()
        val currDelta = latest.delta
            ?: return AlertEvaluationResult(
                triggered = false,
                conditionSnapshot = "Bar delta unavailable on latest candle",
                blockedReason = "Latest candle has no exchange-attributed delta."
            )
        val prevDelta = if (candles.size >= 2) candles[candles.size - 2].delta else null
        val target = condition.value.toDouble()
        val matched = compare(prevDelta, currDelta, condition.op, target)
        val side = if (currDelta >= 0.0) OrderSide.BUY else OrderSide.SELL
        val snapshot = "Delta=${fmt(currDelta)} ${condition.op.symbol} ${fmt(target)}"
        return AlertEvaluationResult(triggered = matched, conditionSnapshot = snapshot, suggestedSide = side)
    }

    private fun evaluatePriceCross(
        condition: AlertCondition.PriceCross,
        candles: List<Candle>
    ): AlertEvaluationResult {
        if (candles.size < 2) {
            return AlertEvaluationResult(false, "${condition.describe()} (need ≥2 bars)")
        }
        val prevClose = candles[candles.size - 2].close
        val currClose = candles.last().close
        val level = condition.level.toDouble()
        val crossed = when (condition.direction) {
            CrossDirection.ABOVE -> prevClose <= level && currClose > level
            CrossDirection.BELOW -> prevClose >= level && currClose < level
        }
        val side = if (condition.direction == CrossDirection.ABOVE) OrderSide.BUY else OrderSide.SELL
        val snapshot = "Close=${fmt(currClose)} ${condition.direction.label} ${fmt(level)}"
        return AlertEvaluationResult(triggered = crossed, conditionSnapshot = snapshot, suggestedSide = side)
    }

    private fun evaluatePattern(
        condition: AlertCondition.PatternDetected,
        context: AlertEvaluationContext
    ): AlertEvaluationResult {
        val hit = condition.patternType in context.detectedPatterns
        // Driven by PatternType.suggestsSellBias so new setups never break this branch.
        val side = if (condition.patternType.suggestsSellBias) OrderSide.SELL else OrderSide.BUY
        val snapshot = if (hit) {
            "Detected ${condition.patternType.displayName} on ${context.timeframe.label}"
        } else {
            "Pattern ${condition.patternType.shortLabel} not active"
        }
        return AlertEvaluationResult(triggered = hit, conditionSnapshot = snapshot, suggestedSide = side)
    }

    private fun evaluateZoneEntry(
        condition: AlertCondition.ZoneEntry,
        context: AlertEvaluationContext
    ): AlertEvaluationResult {
        if (!context.hasRealHistory) {
            return AlertEvaluationResult(
                triggered = false,
                conditionSnapshot = condition.describe(),
                blockedReason = "Zone alerts need real exchange history on ${context.timeframe.label}."
            )
        }
        val hit = com.example.domain.zones.ZoneSignals.latestRetests(context.closedCandles, maxPriorTests = 1)
            .filter { it.scoreBefore >= condition.minScore }
            .firstOrNull {
                when (condition.side) {
                    ZoneEntrySide.DEMAND -> it.zone.isDemand
                    ZoneEntrySide.SUPPLY -> !it.zone.isDemand
                    ZoneEntrySide.ANY -> true
                }
            }
            ?: return AlertEvaluationResult(triggered = false, conditionSnapshot = "No ${condition.side.label} zone entered on ${context.timeframe.label}")
        val z = hit.zone
        val snapshot = "Entered ${z.pattern.label} ${if (z.isDemand) "demand" else "supply"} zone " +
            "${fmt(z.bottom)}–${fmt(z.top)} " +
            "(${com.example.domain.zones.SupplyDemandZones.formatScore(hit.scoreBefore)}/7, " +
            "${if (hit.priorTests == 0) "first retest" else "second test"}) on ${context.timeframe.label}"
        return AlertEvaluationResult(
            triggered = true,
            conditionSnapshot = snapshot,
            suggestedSide = if (z.isDemand) OrderSide.BUY else OrderSide.SELL
        )
    }

    private fun evaluateCustomDsl(expression: String, candles: List<Candle>): AlertEvaluationResult {
        val validation = validateCustomExpression(expression)
        if (validation.isFailure) {
            return AlertEvaluationResult(
                triggered = false,
                conditionSnapshot = expression.trim(),
                blockedReason = validation.exceptionOrNull()?.message
            )
        }

        val orGroups = expression.trim().split(Regex("""\s+OR\s+""", RegexOption.IGNORE_CASE))
        val snapshots = mutableListOf<String>()
        var anyOrPassed = false
        var inferredSide = OrderSide.BUY

        for (group in orGroups) {
            val andClauses = group.split(Regex("""\s+AND\s+""", RegexOption.IGNORE_CASE))
            var allAndPassed = true
            val groupSnaps = mutableListOf<String>()

            for (clause in andClauses) {
                val match = CLAUSE_REGEX.matchEntire(clause) ?: return AlertEvaluationResult(false, expression)
                val lhsOp = parseOperand(match.groupValues[1]) ?: return AlertEvaluationResult(false, expression)
                val op = parseOp(match.groupValues[2]) ?: return AlertEvaluationResult(false, expression)
                val rhsOp = parseOperand(match.groupValues[3]) ?: return AlertEvaluationResult(false, expression)

                val lhsSeries = resolveOperandSeries(lhsOp, candles)
                val rhsSeries = resolveOperandSeries(rhsOp, candles)
                val currLhs = lhsSeries.lastOrNull()
                val prevLhs = if (lhsSeries.size >= 2) lhsSeries[lhsSeries.size - 2] else null
                val currRhs = rhsSeries.lastOrNull()
                val prevRhs = if (rhsSeries.size >= 2) rhsSeries[rhsSeries.size - 2] else null

                if (currLhs == null || currRhs == null) {
                    allAndPassed = false
                    break
                }
                val passed = compareSeries(prevLhs, currLhs, op, prevRhs, currRhs)
                if (!passed) {
                    allAndPassed = false
                    break
                }
                inferredSide = inferSide(op)
                groupSnaps += "${lhsOp.label}=${fmt(currLhs)} ${op.symbol} ${rhsOp.label}=${fmt(currRhs)}"
            }

            if (allAndPassed) {
                anyOrPassed = true
                snapshots += groupSnaps.joinToString(" AND ")
                break
            }
        }

        return AlertEvaluationResult(
            triggered = anyOrPassed,
            conditionSnapshot = if (snapshots.isNotEmpty()) snapshots.first() else expression.trim(),
            suggestedSide = inferredSide
        )
    }

    internal fun computeSeries(ref: IndicatorRef, candles: List<Candle>): List<Double?> {
        val period = ref.period.coerceIn(1, 200)
        val closes = candles.map { it.close }
        return when (ref.type) {
            IndicatorType.CLOSE -> closes
            IndicatorType.OPEN -> candles.map { it.open }
            IndicatorType.HIGH -> candles.map { it.high }
            IndicatorType.LOW -> candles.map { it.low }
            IndicatorType.VOLUME -> candles.map { it.volume }
            IndicatorType.SMA -> TechnicalIndicators.sma(closes, period)
            IndicatorType.EMA -> TechnicalIndicators.ema(closes, period)
            IndicatorType.RSI -> TechnicalIndicators.rsi(closes, period)
            IndicatorType.MACD -> TechnicalIndicators.macd(closes).map { it?.macd }
            IndicatorType.MACD_SIGNAL -> TechnicalIndicators.macd(closes).map { it?.signal }
            IndicatorType.ATR -> TechnicalIndicators.atr(candles, period)
            IndicatorType.VWAP -> computeRunningVwap(candles)
            IndicatorType.DELTA -> candles.map { it.delta }
        }
    }

    private fun computeRunningVwap(candles: List<Candle>): List<Double?> {
        var cumPv = 0.0
        var cumVol = 0.0
        return candles.map { c ->
            val typical = (c.high + c.low + c.close) / 3.0
            val v = c.volume.coerceAtLeast(0.0)
            cumPv += typical * v
            cumVol += v
            if (cumVol > 0.0) cumPv / cumVol else typical
        }
    }

    private fun compare(prev: Double?, curr: Double, op: Op, target: Double): Boolean = when (op) {
        Op.GT -> curr > target
        Op.GTE -> curr >= target
        Op.LT -> curr < target
        Op.LTE -> curr <= target
        Op.CROSSES_ABOVE -> prev != null && prev <= target && curr > target
        Op.CROSSES_BELOW -> prev != null && prev >= target && curr < target
    }

    private fun compareSeries(
        prevL: Double?,
        currL: Double,
        op: Op,
        prevR: Double?,
        currR: Double
    ): Boolean = when (op) {
        Op.GT -> currL > currR
        Op.GTE -> currL >= currR
        Op.LT -> currL < currR
        Op.LTE -> currL <= currR
        Op.CROSSES_ABOVE -> prevL != null && prevR != null && prevL <= prevR && currL > currR
        Op.CROSSES_BELOW -> prevL != null && prevR != null && prevL >= prevR && currL < currR
    }

    private fun inferSide(op: Op): OrderSide = when (op) {
        Op.GT, Op.GTE, Op.CROSSES_ABOVE -> OrderSide.BUY
        Op.LT, Op.LTE, Op.CROSSES_BELOW -> OrderSide.SELL
    }

    private sealed class DslOperand(val label: String) {
        data class NumberConst(val value: Double) : DslOperand(fmt(value))
        data class Indicator(val ref: IndicatorRef) : DslOperand(ref.displayName())
    }

    private fun parseOperand(raw: String): DslOperand? {
        val token = raw.trim()
        token.toDoubleOrNull()?.let { return DslOperand.NumberConst(it) }
        val match = INDICATOR_TOKEN_REGEX.matchEntire(token) ?: return null
        val name = match.groupValues[1].uppercase(Locale.US)
        val type = IndicatorType.entries.firstOrNull { it.name == name } ?: return null
        val period = match.groupValues[2].toIntOrNull() ?: type.defaultPeriod
        return DslOperand.Indicator(IndicatorRef(type, period))
    }

    private fun parseOp(raw: String): Op? = when (raw.trim().uppercase(Locale.US)) {
        ">" -> Op.GT
        ">=" -> Op.GTE
        "<" -> Op.LT
        "<=" -> Op.LTE
        "CROSSES_ABOVE" -> Op.CROSSES_ABOVE
        "CROSSES_BELOW" -> Op.CROSSES_BELOW
        else -> null
    }

    private fun resolveOperandSeries(operand: DslOperand, candles: List<Candle>): List<Double?> =
        when (operand) {
            is DslOperand.NumberConst -> List(candles.size) { operand.value }
            is DslOperand.Indicator -> computeSeries(operand.ref, candles)
        }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}

/**
 * Pure-Kotlin JSON codec (using `kotlinx.serialization.json`) for persisting sealed
 * [AlertCondition], [AlertAction], and [ScanScope] instances in Room without custom reflection.
 */
object AlertRuleCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class ConditionDto(
        val kind: String,
        val ind1Type: String? = null,
        val ind1Period: Int? = null,
        val ind2Type: String? = null,
        val ind2Period: Int? = null,
        val direction: String? = null,
        val op: String? = null,
        val value: String? = null,
        val patternType: String? = null,
        val expression: String? = null
    )

    @Serializable
    private data class ActionDto(
        val kind: String,
        val title: String = "",
        val url: String = "",
        val strategyName: String = "",
        val actionSide: String = "BUY",
        val product: String = "MIS",
        val quantity: Int = 1,
        val suggestedSide: String = "BUY"
    )

    @Serializable
    private data class ScopeDto(
        val kind: String,
        val symbols: List<String> = emptyList()
    )

    fun encodeCondition(condition: AlertCondition): String {
        val dto = when (condition) {
            is AlertCondition.IndicatorCross -> ConditionDto(
                kind = "INDICATOR_CROSS",
                ind1Type = condition.ind1.type.name,
                ind1Period = condition.ind1.period,
                ind2Type = condition.ind2.type.name,
                ind2Period = condition.ind2.period,
                direction = condition.direction.name
            )
            is AlertCondition.IndicatorThreshold -> ConditionDto(
                kind = "INDICATOR_THRESHOLD",
                ind1Type = condition.ind.type.name,
                ind1Period = condition.ind.period,
                op = condition.op.name,
                value = condition.value.toPlainString()
            )
            is AlertCondition.DeltaThreshold -> ConditionDto(
                kind = "DELTA_THRESHOLD",
                op = condition.op.name,
                value = condition.value.toPlainString()
            )
            is AlertCondition.PriceCross -> ConditionDto(
                kind = "PRICE_CROSS",
                value = condition.level.toPlainString(),
                direction = condition.direction.name
            )
            is AlertCondition.PatternDetected -> ConditionDto(
                kind = "PATTERN_DETECTED",
                patternType = condition.patternType.name
            )
            is AlertCondition.ZoneEntry -> ConditionDto(
                kind = "ZONE_ENTRY",
                direction = condition.side.name,
                value = condition.minScore.toString()
            )
            is AlertCondition.Custom -> ConditionDto(
                kind = "CUSTOM",
                expression = condition.expression
            )
        }
        return json.encodeToString(dto)
    }

    fun decodeCondition(raw: String): AlertCondition {
        val dto = json.decodeFromString<ConditionDto>(raw)
        return when (dto.kind) {
            "INDICATOR_CROSS" -> AlertCondition.IndicatorCross(
                ind1 = IndicatorRef(
                    type = IndicatorType.valueOf(dto.ind1Type ?: IndicatorType.EMA.name),
                    period = dto.ind1Period ?: 9
                ),
                ind2 = IndicatorRef(
                    type = IndicatorType.valueOf(dto.ind2Type ?: IndicatorType.EMA.name),
                    period = dto.ind2Period ?: 21
                ),
                direction = CrossDirection.valueOf(dto.direction ?: CrossDirection.ABOVE.name)
            )
            "INDICATOR_THRESHOLD" -> AlertCondition.IndicatorThreshold(
                ind = IndicatorRef(
                    type = IndicatorType.valueOf(dto.ind1Type ?: IndicatorType.RSI.name),
                    period = dto.ind1Period ?: 14
                ),
                op = Op.valueOf(dto.op ?: Op.GT.name),
                value = BigDecimal(dto.value ?: "0")
            )
            "DELTA_THRESHOLD" -> AlertCondition.DeltaThreshold(
                op = Op.valueOf(dto.op ?: Op.GT.name),
                value = BigDecimal(dto.value ?: "0")
            )
            "PRICE_CROSS" -> AlertCondition.PriceCross(
                level = BigDecimal(dto.value ?: "0"),
                direction = CrossDirection.valueOf(dto.direction ?: CrossDirection.ABOVE.name)
            )
            "PATTERN_DETECTED" -> AlertCondition.PatternDetected(
                patternType = PatternType.valueOf(dto.patternType ?: PatternType.BLOCK.name)
            )
            "ZONE_ENTRY" -> AlertCondition.ZoneEntry(
                side = ZoneEntrySide.entries.firstOrNull { it.name == dto.direction } ?: ZoneEntrySide.ANY,
                minScore = dto.value?.toDoubleOrNull() ?: 5.0
            )
            else -> AlertCondition.Custom(dto.expression.orEmpty())
        }
    }

    fun encodeActions(actions: List<AlertAction>): String {
        val dtos = actions.map { action ->
            when (action) {
                is AlertAction.InAppNotification -> ActionDto(kind = "IN_APP", title = action.title)
                is AlertAction.Webhook -> ActionDto(
                    kind = "WEBHOOK",
                    url = action.url,
                    strategyName = action.strategyName,
                    actionSide = action.actionSide,
                    product = action.product,
                    quantity = action.quantity
                )
                is AlertAction.EmitSignal -> ActionDto(
                    kind = "SIGNAL",
                    suggestedSide = action.suggestedSide.name
                )
            }
        }
        return json.encodeToString(dtos)
    }

    fun decodeActions(raw: String): List<AlertAction> {
        val dtos = json.decodeFromString<List<ActionDto>>(raw)
        return dtos.map { dto ->
            when (dto.kind) {
                "WEBHOOK" -> AlertAction.Webhook(
                    url = dto.url,
                    strategyName = dto.strategyName,
                    actionSide = dto.actionSide,
                    product = dto.product,
                    quantity = dto.quantity
                )
                "SIGNAL" -> AlertAction.EmitSignal(
                    suggestedSide = runCatching { OrderSide.valueOf(dto.suggestedSide) }.getOrDefault(OrderSide.BUY)
                )
                else -> AlertAction.InAppNotification(dto.title)
            }
        }
    }

    fun encodeScope(scope: ScanScope): String {
        val dto = when (scope) {
            is ScanScope.SpecificInstruments -> ScopeDto("SPECIFIC", scope.symbols.sorted())
            ScanScope.Watchlist -> ScopeDto("WATCHLIST")
            ScanScope.All -> ScopeDto("ALL")
        }
        return json.encodeToString(dto)
    }

    fun decodeScope(raw: String): ScanScope {
        val dto = json.decodeFromString<ScopeDto>(raw)
        return when (dto.kind) {
            "SPECIFIC" -> ScanScope.SpecificInstruments(dto.symbols.toSet())
            "WATCHLIST" -> ScanScope.Watchlist
            else -> ScanScope.All
        }
    }

    fun encodeWebhookPayload(payload: OpenAlgoWebhookPayload): String = json.encodeToString(payload)
}
