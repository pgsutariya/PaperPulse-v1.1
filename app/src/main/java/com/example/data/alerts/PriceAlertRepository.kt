package com.example.data.alerts

import com.example.data.local.PriceAlertDao
import com.example.data.local.PriceAlertEntity
import com.example.data.notifications.TradeNotificationManager
import com.example.data.repository.MarketDataRepository
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

enum class PriceAlertCondition(val label: String, val symbolText: String) {
    ABOVE("Price rises to or above", "≥"),
    BELOW("Price falls to or below", "≤")
}

enum class AlertTriggerKind(
    val label: String,
    val shortLabel: String,
    val requiresPriceTarget: Boolean,
    val defaultCondition: PriceAlertCondition?
) {
    PRICE("Price Level", "Price", true, null),
    EMA11_CROSS_ABOVE("11 EMA Cross Above", "11 EMA ↑", false, PriceAlertCondition.ABOVE),
    EMA11_CROSS_BELOW("11 EMA Cross Below", "11 EMA ↓", false, PriceAlertCondition.BELOW),
    VWAP_CROSS_ABOVE("VWAP Cross Above", "VWAP ↑", false, PriceAlertCondition.ABOVE),
    VWAP_CROSS_BELOW("VWAP Cross Below", "VWAP ↓", false, PriceAlertCondition.BELOW)
}

data class PriceAlert(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val targetPrice: BigDecimal,
    val condition: PriceAlertCondition,
    val note: String = "",
    val isActive: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val triggeredAtMillis: Long? = null,
    val triggeredPrice: BigDecimal? = null,
    val triggerKind: AlertTriggerKind = AlertTriggerKind.PRICE
)

data class TriggeredPriceAlertEvent(
    val alert: PriceAlert,
    val hitPrice: BigDecimal,
    val title: String,
    val message: String
)

/**
 * Manages persistent Watchlist Price Alerts and evaluates them in real time
 * against incoming market ticks, dispatching both Android system notifications
 * and in-app alert events immediately when a target price is hit.
 */
@Singleton
class PriceAlertRepository @Inject constructor(
    private val priceAlertDao: PriceAlertDao,
    private val marketDataRepository: MarketDataRepository,
    private val notificationManager: TradeNotificationManager,
    private val applicationScope: CoroutineScope
) {
    val allAlerts: Flow<List<PriceAlert>> = priceAlertDao.observeAll().map { list ->
        list.mapNotNull { it.toDomainOrNull() }
    }

    val activeAlerts: Flow<List<PriceAlert>> = priceAlertDao.observeActive().map { list ->
        list.mapNotNull { it.toDomainOrNull() }
    }

    private val _triggeredEvents = MutableSharedFlow<TriggeredPriceAlertEvent>(extraBufferCapacity = 16)
    val triggeredEvents: SharedFlow<TriggeredPriceAlertEvent> = _triggeredEvents.asSharedFlow()

    private val activeBySymbol = ConcurrentHashMap<String, List<PriceAlert>>()
    private val triggeredGuard = ConcurrentHashMap.newKeySet<String>()
    private val started = AtomicBoolean(false)

    fun startMonitoring() {
        if (!started.compareAndSet(false, true)) return

        applicationScope.launch(Dispatchers.IO) {
            activeAlerts.collect { alerts ->
                val grouped = alerts.groupBy { it.symbol.uppercase(Locale.US) }
                activeBySymbol.clear()
                activeBySymbol.putAll(grouped)
                val activeIds = alerts.map { it.id }.toSet()
                triggeredGuard.retainAll(activeIds)
            }
        }

        applicationScope.launch(Dispatchers.Default) {
            marketDataRepository.ticks.collect { tick ->
                if (activeBySymbol.isEmpty()) return@collect
                evaluatePrice(tick.symbol, tick.ltp)
            }
        }
    }

    suspend fun createAlert(
        instrument: Instrument,
        targetPrice: BigDecimal,
        condition: PriceAlertCondition? = null,
        note: String = "",
        triggerKind: AlertTriggerKind = AlertTriggerKind.PRICE
    ): Result<PriceAlert> {
        val effectivePrice = if (triggerKind.requiresPriceTarget) {
            if (targetPrice <= BigDecimal.ZERO) {
                return Result.failure(IllegalArgumentException("Target price must be greater than zero."))
            }
            targetPrice
        } else {
            instrument.ltp.takeIf { it > BigDecimal.ZERO } ?: targetPrice.max(BigDecimal("0.01"))
        }
        val resolvedCondition = triggerKind.defaultCondition
            ?: condition
            ?: inferCondition(effectivePrice, instrument.ltp)
        val alert = PriceAlert(
            id = "pa_${UUID.randomUUID().toString().take(12)}",
            symbol = instrument.symbol,
            segment = instrument.segment,
            targetPrice = effectivePrice,
            condition = resolvedCondition,
            note = note.trim().take(80),
            isActive = true,
            createdAtMillis = System.currentTimeMillis(),
            triggerKind = triggerKind
        )
        priceAlertDao.upsert(alert.toEntity())
        return Result.success(alert)
    }

    suspend fun updateAlertTargetPrice(
        alertId: String,
        newTargetPrice: BigDecimal,
        currentLtp: BigDecimal
    ): Result<BigDecimal> {
        if (newTargetPrice <= BigDecimal.ZERO) {
            return Result.failure(IllegalArgumentException("Target price must be greater than zero."))
        }
        val nextCondition = inferCondition(newTargetPrice, currentLtp)
        triggeredGuard.remove(alertId)
        priceAlertDao.updateTargetPrice(
            id = alertId,
            targetPrice = newTargetPrice.toPlainString(),
            condition = nextCondition.name
        )
        return Result.success(newTargetPrice)
    }

    suspend fun rearmAlert(alert: PriceAlert, currentLtp: BigDecimal) {
        val nextCondition = alert.triggerKind.defaultCondition ?: inferCondition(alert.targetPrice, currentLtp)
        triggeredGuard.remove(alert.id)
        priceAlertDao.rearm(alert.id, nextCondition.name)
    }

    suspend fun deleteAlert(alertId: String) {
        triggeredGuard.remove(alertId)
        priceAlertDao.deleteById(alertId)
    }

    suspend fun clearTriggeredAlerts() {
        priceAlertDao.deleteTriggered()
    }

    fun hasSystemNotificationPermission(): Boolean = notificationManager.hasSystemPermission()

    suspend fun evaluateIndicatorCrosses(
        symbol: String,
        prevClose: Double?,
        currClose: Double?,
        prevEma11: Double?,
        currEma11: Double?,
        prevVwap: Double?,
        currVwap: Double?
    ) {
        if (prevClose == null || currClose == null || !currClose.isFinite() || currClose <= 0.0) return
        val alertsForSymbol = activeBySymbol[symbol.uppercase(Locale.US)] ?: return
        for (alert in alertsForSymbol) {
            if (!alert.isActive || alert.triggerKind == AlertTriggerKind.PRICE) continue
            val (prevInd, currInd) = when (alert.triggerKind) {
                AlertTriggerKind.EMA11_CROSS_ABOVE, AlertTriggerKind.EMA11_CROSS_BELOW -> prevEma11 to currEma11
                AlertTriggerKind.VWAP_CROSS_ABOVE, AlertTriggerKind.VWAP_CROSS_BELOW -> prevVwap to currVwap
                AlertTriggerKind.PRICE -> null to null
            }
            if (isIndicatorCrossMet(alert.triggerKind, prevClose, currClose, prevInd, currInd)) {
                if (!triggeredGuard.add(alert.id)) continue
                triggerAlert(alert, BigDecimal.valueOf(currClose))
            }
        }
    }

    private suspend fun evaluatePrice(symbol: String, currentLtp: BigDecimal) {
        if (currentLtp <= BigDecimal.ZERO) return
        val alertsForSymbol = activeBySymbol[symbol.uppercase(Locale.US)] ?: return
        for (alert in alertsForSymbol) {
            if (!alert.isActive || alert.triggerKind != AlertTriggerKind.PRICE) continue
            if (isConditionMet(alert.condition, alert.targetPrice, currentLtp)) {
                if (!triggeredGuard.add(alert.id)) continue
                triggerAlert(alert, currentLtp)
            }
        }
    }

    private suspend fun triggerAlert(alert: PriceAlert, hitPrice: BigDecimal) {
        val now = System.currentTimeMillis()
        priceAlertDao.markTriggered(
            id = alert.id,
            triggeredAtMillis = now,
            triggeredPrice = hitPrice.toPlainString()
        )
        val targetFmt = RiskMath.formatPrice(alert.targetPrice, alert.segment)
        val hitFmt = RiskMath.formatPrice(hitPrice, alert.segment)
        val title = if (alert.triggerKind == AlertTriggerKind.PRICE) {
            "Price Alert Hit: ${alert.symbol}"
        } else {
            "${alert.triggerKind.label}: ${alert.symbol}"
        }
        val noteSuffix = if (alert.note.isNotBlank()) " • ${alert.note}" else ""
        val body = if (alert.triggerKind == AlertTriggerKind.PRICE) {
            "${alert.symbol} reached $hitFmt (target ${alert.condition.symbolText} $targetFmt)$noteSuffix"
        } else {
            "${alert.symbol} triggered ${alert.triggerKind.label} @ $hitFmt$noteSuffix"
        }

        notificationManager.notifyPriceAlert(title = title, body = body)
        _triggeredEvents.tryEmit(
            TriggeredPriceAlertEvent(
                alert = alert.copy(
                    isActive = false,
                    triggeredAtMillis = now,
                    triggeredPrice = hitPrice
                ),
                hitPrice = hitPrice,
                title = title,
                message = body
            )
        )
    }

    private fun PriceAlert.toEntity(): PriceAlertEntity = PriceAlertEntity(
        id = id,
        symbol = symbol,
        segment = segment.name,
        targetPrice = targetPrice.toPlainString(),
        condition = condition.name,
        note = note,
        isActive = isActive,
        createdAtMillis = createdAtMillis,
        triggeredAtMillis = triggeredAtMillis,
        triggeredPrice = triggeredPrice?.toPlainString(),
        alertKind = triggerKind.name
    )

    private fun PriceAlertEntity.toDomainOrNull(): PriceAlert? {
        val seg = runCatching { MarketSegment.valueOf(segment) }.getOrNull() ?: return null
        val cond = runCatching { PriceAlertCondition.valueOf(condition) }.getOrNull() ?: PriceAlertCondition.ABOVE
        val kind = runCatching { AlertTriggerKind.valueOf(alertKind) }.getOrDefault(AlertTriggerKind.PRICE)
        val target = targetPrice.toBigDecimalOrNull() ?: return null
        val trigPrice = triggeredPrice?.toBigDecimalOrNull()
        return PriceAlert(
            id = id,
            symbol = symbol,
            segment = seg,
            targetPrice = target,
            condition = cond,
            note = note,
            isActive = isActive,
            createdAtMillis = createdAtMillis,
            triggeredAtMillis = triggeredAtMillis,
            triggeredPrice = trigPrice,
            triggerKind = kind
        )
    }

    companion object {
        /**
         * Determines default trigger direction relative to current LTP:
         * if target >= LTP -> ABOVE (trigger when price rises to or above target),
         * if target < LTP -> BELOW (trigger when price drops to or below target).
         */
        fun inferCondition(targetPrice: BigDecimal, currentLtp: BigDecimal): PriceAlertCondition {
            return if (targetPrice >= currentLtp) {
                PriceAlertCondition.ABOVE
            } else {
                PriceAlertCondition.BELOW
            }
        }

        fun isConditionMet(
            condition: PriceAlertCondition,
            targetPrice: BigDecimal,
            currentLtp: BigDecimal
        ): Boolean {
            return when (condition) {
                PriceAlertCondition.ABOVE -> currentLtp >= targetPrice
                PriceAlertCondition.BELOW -> currentLtp <= targetPrice
            }
        }

        fun isIndicatorCrossMet(
            kind: AlertTriggerKind,
            prevClose: Double,
            currClose: Double,
            prevIndicator: Double?,
            currIndicator: Double?
        ): Boolean {
            if (prevIndicator == null || currIndicator == null) return false
            if (!prevClose.isFinite() || !currClose.isFinite() || !prevIndicator.isFinite() || !currIndicator.isFinite()) {
                return false
            }
            return when (kind) {
                AlertTriggerKind.EMA11_CROSS_ABOVE, AlertTriggerKind.VWAP_CROSS_ABOVE ->
                    prevClose <= prevIndicator && currClose > currIndicator
                AlertTriggerKind.EMA11_CROSS_BELOW, AlertTriggerKind.VWAP_CROSS_BELOW ->
                    prevClose >= prevIndicator && currClose < currIndicator
                AlertTriggerKind.PRICE -> false
            }
        }
    }
}
