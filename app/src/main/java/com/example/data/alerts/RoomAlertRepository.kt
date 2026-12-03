package com.example.data.alerts

import com.example.data.local.AlertEventDao
import com.example.data.local.AlertRuleDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.alerts.AlertEvent
import com.example.domain.alerts.AlertRepository
import com.example.domain.alerts.AlertRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed [AlertRepository] persisting declarative alert rules and chronological alert events.
 */
@Singleton
class RoomAlertRepository @Inject constructor(
    private val ruleDao: AlertRuleDao,
    private val eventDao: AlertEventDao
) : AlertRepository {

    override val rules: Flow<List<AlertRule>> = ruleDao.observeRules()
        .map { entities -> entities.mapNotNull { runCatching { it.toDomain() }.getOrNull() } }

    override val events: Flow<List<AlertEvent>> = eventDao.observeEvents()
        .map { entities -> entities.map { it.toDomain() } }

    override suspend fun saveRule(rule: AlertRule) {
        ruleDao.upsertRule(rule.toEntity())
    }

    override suspend fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        ruleDao.setEnabled(ruleId, enabled)
    }

    override suspend fun deleteRule(ruleId: String) {
        ruleDao.deleteRule(ruleId)
    }

    override suspend fun recordEvent(event: AlertEvent) {
        eventDao.insertEvent(event.toEntity())
    }

    override suspend fun clearHistory() {
        eventDao.clearEvents()
    }
}
