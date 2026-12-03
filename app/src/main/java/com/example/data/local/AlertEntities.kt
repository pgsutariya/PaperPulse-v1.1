package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.alerts.AlertEvent
import com.example.domain.alerts.AlertRule
import com.example.domain.alerts.AlertRuleCodec
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.signal.Timeframe
import java.math.BigDecimal

/**
 * Room entity persisting user-configured declarative [AlertRule]s.
 */
@Entity(
    tableName = "alert_rules",
    indices = [Index(value = ["createdAtMillis"])]
)
data class AlertRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val conditionJson: String,
    val actionsJson: String,
    val scanScopeJson: String,
    val timeframe: String,
    val isEnabled: Boolean,
    val createdAtMillis: Long
)

/**
 * Room entity persisting triggered alert history chronologically with condition snapshot.
 */
@Entity(
    tableName = "alert_events",
    indices = [
        Index(value = ["triggeredAtMillis"]),
        Index(value = ["ruleId"])
    ]
)
data class AlertEventEntity(
    @PrimaryKey val id: String,
    val ruleId: String,
    val ruleName: String,
    val symbol: String,
    val segment: String,
    val timeframe: String,
    val triggeredPrice: String,
    val suggestedSide: String,
    val conditionSnapshot: String,
    val triggeredAtMillis: Long,
    val webhookStatus: String?
)

fun AlertRule.toEntity(): AlertRuleEntity = AlertRuleEntity(
    id = id,
    name = name,
    conditionJson = AlertRuleCodec.encodeCondition(condition),
    actionsJson = AlertRuleCodec.encodeActions(actions),
    scanScopeJson = AlertRuleCodec.encodeScope(scanScope),
    timeframe = timeframe.name,
    isEnabled = isEnabled,
    createdAtMillis = if (createdAtMillis > 0L) createdAtMillis else System.currentTimeMillis()
)

fun AlertRuleEntity.toDomain(): AlertRule = AlertRule(
    id = id,
    name = name,
    condition = AlertRuleCodec.decodeCondition(conditionJson),
    actions = AlertRuleCodec.decodeActions(actionsJson),
    scanScope = AlertRuleCodec.decodeScope(scanScopeJson),
    isEnabled = isEnabled,
    timeframe = runCatching { Timeframe.valueOf(timeframe) }.getOrDefault(Timeframe.M5),
    createdAtMillis = createdAtMillis
)

fun AlertEvent.toEntity(): AlertEventEntity = AlertEventEntity(
    id = id,
    ruleId = ruleId,
    ruleName = ruleName,
    symbol = symbol,
    segment = segment.name,
    timeframe = timeframe.name,
    triggeredPrice = triggeredPrice.toPlainString(),
    suggestedSide = suggestedSide.name,
    conditionSnapshot = conditionSnapshot,
    triggeredAtMillis = triggeredAtMillis,
    webhookStatus = webhookStatus
)

fun AlertEventEntity.toDomain(): AlertEvent = AlertEvent(
    id = id,
    ruleId = ruleId,
    ruleName = ruleName,
    symbol = symbol,
    segment = runCatching { MarketSegment.valueOf(segment) }.getOrDefault(MarketSegment.NSE),
    timeframe = runCatching { Timeframe.valueOf(timeframe) }.getOrDefault(Timeframe.M5),
    triggeredPrice = runCatching { BigDecimal(triggeredPrice) }.getOrDefault(BigDecimal.ZERO),
    suggestedSide = runCatching { OrderSide.valueOf(suggestedSide) }.getOrDefault(OrderSide.BUY),
    conditionSnapshot = conditionSnapshot,
    triggeredAtMillis = triggeredAtMillis,
    webhookStatus = webhookStatus
)
