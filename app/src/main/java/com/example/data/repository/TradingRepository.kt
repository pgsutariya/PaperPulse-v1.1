package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.engine.ExecutionEngine
import com.example.data.engine.TradingLedgerService
import com.example.data.local.AccountDao
import com.example.data.local.InstrumentDao
import com.example.data.local.OcoLinkDao
import com.example.data.local.OcoLinkEntity
import com.example.data.local.OrderDao
import com.example.data.local.OrderEntity
import com.example.data.local.PaperPulseDatabase
import com.example.data.local.PositionDao
import com.example.data.local.SeedData
import com.example.data.local.TradeJournalDao
import com.example.data.local.toDomain
import com.example.domain.engine.MarketClock
import com.example.domain.engine.PriceAwareExecutionDecision
import com.example.domain.engine.PriceAwareExecutionService
import com.example.domain.engine.RiskMath
import com.example.domain.model.AccountState
import com.example.domain.model.ExitReason
import com.example.domain.model.InstrumentType
import com.example.domain.model.Order
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderStatus
import com.example.domain.model.OrderType
import com.example.domain.model.Position
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.TradeJournalEntry
import com.example.domain.model.TrailMode
import com.example.domain.model.ValidityState
import com.example.domain.model.ValidityType
import com.example.domain.strategy.RiskGuardrailEvaluator
import com.example.domain.strategy.RiskGuardrailStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.math.BigDecimal
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TradingRepository private constructor(
    private val database: PaperPulseDatabase,
    private val instrumentDao: InstrumentDao,
    private val orderDao: OrderDao,
    private val positionDao: PositionDao,
    private val ocoLinkDao: OcoLinkDao,
    private val tradeJournalDao: TradeJournalDao,
    private val accountDao: AccountDao,
    private val prefsRepository: TradingPreferencesRepository,
    private val ledgerService: TradingLedgerService,
    private val executionEngine: ExecutionEngine,
    private val notificationManager: com.example.data.notifications.TradeNotificationManager?,
    @Suppress("UNUSED_PARAMETER") internalTag: Boolean,
    /**
     * Clock for the intraday square-off *guard* only — the one wall-clock read here that decides
     * whether an action is allowed rather than stamping a record.
     *
     * It is injectable because reading the real clock made three integration tests fail only
     * between 15:15 and 15:30 IST: `placeOrder` refuses an INTRADAY order inside NSE's square-off
     * window, so a CI run that happened to land in those fifteen minutes failed, and every run
     * outside them passed. Record timestamps deliberately still use the real clock — pinning those
     * would change what the ledger writes, which is not what this is for.
     */
    private val squareOffClock: () -> Long = { System.currentTimeMillis() }
) {
    @Inject
    constructor(
        database: PaperPulseDatabase,
        instrumentDao: InstrumentDao,
        orderDao: OrderDao,
        positionDao: PositionDao,
        ocoLinkDao: OcoLinkDao,
        tradeJournalDao: TradeJournalDao,
        accountDao: AccountDao,
        prefsRepository: TradingPreferencesRepository,
        ledgerService: TradingLedgerService,
        executionEngine: ExecutionEngine,
        notificationManager: com.example.data.notifications.TradeNotificationManager
    ) : this(
        database, instrumentDao, orderDao, positionDao, ocoLinkDao,
        tradeJournalDao, accountDao, prefsRepository, ledgerService,
        executionEngine, notificationManager, true
    )

    constructor(
        database: PaperPulseDatabase,
        instrumentDao: InstrumentDao,
        orderDao: OrderDao,
        positionDao: PositionDao,
        ocoLinkDao: OcoLinkDao,
        tradeJournalDao: TradeJournalDao,
        accountDao: AccountDao,
        prefsRepository: TradingPreferencesRepository,
        ledgerService: TradingLedgerService,
        executionEngine: ExecutionEngine,
        squareOffClock: () -> Long = { System.currentTimeMillis() }
    ) : this(
        database, instrumentDao, orderDao, positionDao, ocoLinkDao,
        tradeJournalDao, accountDao, prefsRepository, ledgerService,
        executionEngine, null, false, squareOffClock
    )

    val orders: Flow<List<Order>> = orderDao.observeAll().map { list -> list.map { it.toDomain() } }
    val positions: Flow<List<Position>> = positionDao.observeAll().map { list -> list.map { it.toDomain() } }
    val journalEntries: Flow<List<TradeJournalEntry>> = tradeJournalDao.observeAll().map { list -> list.map { it.toDomain() } }
    val accountState: Flow<AccountState> = accountDao.observeAccount().map { (it ?: SeedData.defaultAccount()).toDomain() }
    val capitalTransactions: Flow<List<com.example.domain.model.CapitalTransaction>> =
        database.capitalTransactionDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeRiskGuardrailStatus(isUsdBook: Boolean = false): Flow<RiskGuardrailStatus> = combine(
        prefsRepository.riskGuardrailConfigFlow,
        accountState,
        journalEntries
    ) { guardrailConfig, account, entries ->
        RiskGuardrailEvaluator.evaluate(
            config = guardrailConfig,
            accountState = account,
            journalEntries = entries,
            isUsdBook = isUsdBook
        )
    }

    suspend fun placeOrder(request: OrderPlacementRequest): Result<String> {
        val instrument = instrumentDao.getBySymbol(request.symbol)
            ?: return Result.failure(IllegalArgumentException("Instrument not found: ${request.symbol}"))

        if (request.quantity <= 0) {
            return Result.failure(IllegalArgumentException("Quantity must be greater than zero"))
        }
        if (request.productType == ProductType.CARRY_FORWARD && !instrument.supportsCarryForward) {
            return Result.failure(IllegalArgumentException("${instrument.symbol} only supports Intraday paper trading"))
        }

        if (instrument.type != InstrumentType.STOCK && instrument.lotSize > 1 && request.quantity % instrument.lotSize != 0) {
            return Result.failure(
                IllegalArgumentException("Quantity must be a multiple of lot size ${instrument.lotSize}")
            )
        }

        val nowMillis = squareOffClock()
        val customSquareOff = runCatching { prefsRepository.getCustomSquareOffConfig() }.getOrNull()
        if (request.productType == ProductType.INTRADAY &&
            MarketClock.isIntradaySquareOffTime(instrument.segment, instrument.type, nowMillis, customSquareOff)
        ) {
            val sqLabel = MarketClock.intradaySquareOffLabel(instrument.segment, instrument.type, customSquareOff)
            return Result.failure(
                IllegalStateException("Intraday (MIS) orders are blocked during the $sqLabel square-off window — use Carry Forward")
            )
        }
        val config = prefsRepository.getConfig()
        val accountForGuardrail = (accountDao.getAccount() ?: SeedData.defaultAccount()).toDomain()
        val guardrailConfig = prefsRepository.getRiskGuardrailConfig()
        if (guardrailConfig.enabled) {
            val todayEntries = tradeJournalDao.getAllOnce().map { it.toDomain() }
            val guardrailStatus = RiskGuardrailEvaluator.evaluate(
                config = guardrailConfig,
                accountState = accountForGuardrail,
                journalEntries = todayEntries,
                isUsdBook = instrument.segment.isUsdDenominated,
                nowMillis = nowMillis
            )
            if (guardrailStatus.isLocked) {
                val reason = guardrailStatus.primaryReason ?: "Daily risk guardrail locked"
                return Result.failure(
                    IllegalStateException("Risk Guardrail Lock: $reason. Exits stay open; adjust or override in Journal.")
                )
            }
        }

        // Price-Aware Execution Guard: cross-references Signal Target Entry Price against live
        // order book liquidity & user-defined slippage tolerance so orders never fill immediately
        // at unfavorable market prices (e.g. LTP at 110 or 90 when Signal Entry is 100).
        val executionPlan = if (request.priceAwareGuardEnabled && request.targetEntryPrice != null) {
            PriceAwareExecutionService.evaluate(
                instrument = instrument.toDomain(),
                side = request.side,
                quantity = request.quantity,
                requestedOrderType = request.orderType,
                targetEntryPrice = request.targetEntryPrice,
                userLimitPrice = request.limitPrice,
                userTriggerPrice = request.triggerPrice,
                slippageTolerancePercent = request.slippageTolerancePercent,
                priceAwareGuardEnabled = true
            )
        } else {
            null
        }

        val effectiveOrderType = executionPlan?.effectiveOrderType ?: request.orderType
        val effectiveLimitPrice = executionPlan?.effectiveLimitPrice ?: request.limitPrice
        val effectiveTriggerPrice = executionPlan?.effectiveTriggerPrice ?: request.triggerPrice
        val effectiveRequest = request.copy(
            orderType = effectiveOrderType,
            limitPrice = effectiveLimitPrice,
            triggerPrice = effectiveTriggerPrice
        )

        val referencePrice = effectiveLimitPrice ?: effectiveTriggerPrice ?: instrument.ltp
        validateRiskGeometry(effectiveRequest, referencePrice)?.let { return Result.failure(IllegalArgumentException(it)) }
        val requiredMargin = ledgerService.computeRequiredMargin(
            productType = request.productType,
            price = referencePrice,
            quantity = request.quantity,
            instrumentType = instrument.type
        )
        val account = accountDao.getAccount() ?: SeedData.defaultAccount()
        // USD wallet covers CRYPTO, US_STOCK and FOREX — all three are quoted in USD.
        val isCrypto = instrument.segment.isUsdDenominated
        val availableMargin = if (isCrypto) account.cryptoAvailableMargin else account.availableMargin
        if (availableMargin < requiredMargin) {
            return Result.failure(
                IllegalStateException(
                    "Insufficient margin: need ${RiskMath.formatCurrency(requiredMargin, instrument.segment)}, available ${RiskMath.formatCurrency(availableMargin, instrument.segment)}"
                )
            )
        }

        val expiresAtMillis = MarketClock.computeExpiryMillis(
            validityType = request.validityType,
            segment = instrument.segment,
            gttDays = request.gttDays,
            gtdDateMillis = request.gtdDateMillis,
            nowMillis = nowMillis,
            instrumentType = instrument.type
        )

        val estTurnover = referencePrice.multiply(BigDecimal(request.quantity))
        val estCharges = RiskMath.calculateOrderCharges(
            segment = instrument.segment,
            instrumentType = instrument.type,
            productType = request.productType,
            side = request.side,
            turnover = estTurnover,
            flatBrokeragePerOrder = config.flatBrokerage,
            cryptoFeePercent = config.cryptoFeePercent
        )

        val pendingReason = when (executionPlan?.decision) {
            PriceAwareExecutionDecision.PROTECTED_LIMIT_AT_ENTRY ->
                "Price-Aware Limit @ Entry ${RiskMath.formatPrice(effectiveLimitPrice ?: referencePrice, instrument.segment)} (LTP outside ±${String.format(java.util.Locale.US, "%.2f", request.slippageTolerancePercent)}%)"
            PriceAwareExecutionDecision.PROTECTED_STOP_LIMIT_ENTRY ->
                "Price-Aware SL-Limit Trigger @ Entry ${RiskMath.formatPrice(effectiveTriggerPrice ?: referencePrice, instrument.segment)} (waiting for entry zone)"
            else -> "Waiting for ${effectiveOrderType.label} trigger"
        }

        val normalizedBookId = com.example.domain.model.PaperBook.fromId(request.bookId).id
        val scheduledAt = request.scheduledActivationMillis?.takeIf { it > nowMillis }
        val scheduledPendingReason = scheduledAt?.let { ts ->
            "Scheduled OCO/Order for ${MarketClock.formatIstShortTime(ts)} IST • $pendingReason"
        } ?: pendingReason

        val orderId = UUID.randomUUID().toString()
        val entryOrder = OrderEntity(
            id = orderId,
            symbol = instrument.symbol,
            segment = instrument.segment,
            instrumentType = instrument.type,
            side = request.side,
            orderType = effectiveOrderType,
            productType = request.productType,
            quantity = request.quantity,
            limitPrice = effectiveLimitPrice?.let { RiskMath.roundToTick(it, instrument.tickSize) },
            triggerPrice = effectiveTriggerPrice?.let { RiskMath.roundToTick(it, instrument.tickSize) },
            filledPrice = null,
            status = OrderStatus.PENDING,
            validityType = request.validityType,
            gttDays = if (request.validityType == ValidityType.GTT) request.gttDays.coerceIn(1, 365) else null,
            expiresAtMillis = expiresAtMillis,
            validityState = ValidityState.ACTIVE,
            ocoGroupId = null,
            parentOrderId = null,
            legRole = "ENTRY",
            attachedSlMode = if (request.slEnabled) request.slMode else null,
            attachedSlValue = if (request.slEnabled) request.slValue else null,
            attachedTargetMode = if (request.targetEnabled) request.targetMode else null,
            attachedTargetValue = if (request.targetEnabled) request.targetValue else null,
            attachedTslEnabled = request.slEnabled && request.tslEnabled,
            attachedTslMode = if (request.slEnabled && request.tslEnabled) request.tslMode else null,
            attachedTslValue = if (request.slEnabled && request.tslEnabled) request.tslValue else null,
            attachedTrailingTargetEnabled = request.targetEnabled && request.trailingTargetEnabled,
            attachedTrailingTargetMode = if (request.targetEnabled && request.trailingTargetEnabled) request.trailingTargetMode else null,
            attachedTrailingTargetValue = if (request.targetEnabled && request.trailingTargetEnabled) request.trailingTargetValue else null,
            statusReason = scheduledPendingReason,
            createdAtMillis = nowMillis,
            updatedAtMillis = nowMillis,
            lotSize = instrument.lotSize,
            brokerage = estCharges.brokerage,
            sttCtt = estCharges.sttCtt,
            exchangeCharges = estCharges.exchangeCharges,
            sebiCharges = estCharges.sebiCharges,
            stampDuty = estCharges.stampDuty,
            gst = estCharges.gst,
            totalCharges = estCharges.total,
            strategyTag = request.strategyTag?.trim()?.trimStart('#')?.takeIf { it.isNotEmpty() },
            bookId = normalizedBookId,
            scheduledActivationMillis = scheduledAt
        )

        val immediateFill = (scheduledAt == null) && (
            effectiveOrderType == OrderType.MARKET ||
                (effectiveOrderType == OrderType.BRACKET && effectiveLimitPrice == null)
            )

        val qtyLabel = RiskMath.formatQtyWithLots(request.quantity, instrument.lotSize)
        return if (immediateFill) {
            val filled = ledgerService.fillEntryOrder(entryOrder, instrument.ltp, instrument, config, nowMillis)
            if (filled) {
                val msg = "Executed ${request.side.name} ${instrument.symbol} • Qty $qtyLabel @ ${RiskMath.formatPrice(instrument.ltp, instrument.segment)}"
                notificationManager?.notifyTradeActivity("Trade Executed", msg)
                Result.success(msg)
            } else {
                Result.failure(IllegalStateException("Order rejected at fill: insufficient margin"))
            }
        } else {
            orderDao.upsert(entryOrder)
            val entryLabel = when {
                effectiveTriggerPrice != null && effectiveLimitPrice != null ->
                    "Trig ${RiskMath.formatPrice(effectiveTriggerPrice, instrument.segment)} / Cap ${RiskMath.formatPrice(effectiveLimitPrice, instrument.segment)}"
                effectiveLimitPrice != null ->
                    "Entry Limit ${RiskMath.formatPrice(effectiveLimitPrice, instrument.segment)}"
                effectiveTriggerPrice != null ->
                    "Trig ${RiskMath.formatPrice(effectiveTriggerPrice, instrument.segment)}"
                else -> request.validityType.label
            }
            val guardPrefix = if (executionPlan?.wasConvertedToProtectedOrder == true) "Price-Aware " else ""
            val schedPrefix = scheduledAt?.let { "Scheduled @ ${MarketClock.formatIstShortTime(it)} IST • " } ?: ""
            val msg = "Placed $schedPrefix$guardPrefix${effectiveOrderType.label} ${request.side.name} ${instrument.symbol} • Qty $qtyLabel @ $entryLabel"
            notificationManager?.notifyTradeActivity("Pending Order Placed", msg)
            Result.success(msg)
        }
    }

    /**
     * Rejects SL/Target values on the wrong side of the entry (e.g. a BUY with SL above entry would
     * be stopped out on the first tick) and impossible percentages.
     */
    private fun validateRiskGeometry(request: OrderPlacementRequest, entryRef: BigDecimal): String? {
        val isBuy = request.side == OrderSide.BUY
        if (request.slEnabled) {
            val v = request.slValue ?: return "Enter a Stop Loss value"
            if (v <= BigDecimal.ZERO) return "Stop Loss must be greater than zero"
            when (request.slMode) {
                RiskInputMode.PRICE -> {
                    if (isBuy && v >= entryRef) return "Stop Loss must be below the entry price for a BUY"
                    if (!isBuy && v <= entryRef) return "Stop Loss must be above the entry price for a SELL"
                }
                RiskInputMode.PERCENT -> if (isBuy && v >= BigDecimal("100")) return "Stop Loss % must be below 100"
            }
        }
        if (request.targetEnabled) {
            val v = request.targetValue ?: return "Enter a Target value"
            if (v <= BigDecimal.ZERO) return "Target must be greater than zero"
            when (request.targetMode) {
                RiskInputMode.PRICE -> {
                    if (isBuy && v <= entryRef) return "Target must be above the entry price for a BUY"
                    if (!isBuy && v >= entryRef) return "Target must be below the entry price for a SELL"
                }
                RiskInputMode.PERCENT -> if (!isBuy && v >= BigDecimal("100")) return "Target % must be below 100 for a SELL"
            }
        }
        return null
    }

    suspend fun cancelOrder(orderId: String): Result<Unit> = executionEngine.withEngineLock {
        val nowMillis = System.currentTimeMillis()
        database.withTransaction {
            val order = orderDao.getById(orderId) ?: return@withTransaction
            if (order.status != OrderStatus.PENDING) return@withTransaction

            orderDao.upsert(
                order.copy(
                    status = OrderStatus.CANCELLED,
                    validityState = ValidityState.CANCELLED,
                    statusReason = "Cancelled by user",
                    updatedAtMillis = nowMillis
                )
            )

            // If this was a protective leg on an open position, clear the link & OCO status on the position
            if (order.legRole == "SL" || order.legRole == "TARGET") {
                positionDao.getBySymbol(order.symbol).forEach { pos ->
                    if (pos.slOrderId == order.id) {
                        pos.ocoGroupId?.let { ocoLinkDao.deactivate(it) }
                        positionDao.upsert(
                            pos.copy(
                                slOrderId = null,
                                activeSlPrice = null,
                                ocoGroupId = null,
                                isTslEnabled = false,
                                updatedAtMillis = nowMillis
                            )
                        )
                    } else if (pos.targetOrderId == order.id) {
                        pos.ocoGroupId?.let { ocoLinkDao.deactivate(it) }
                        positionDao.upsert(
                            pos.copy(
                                targetOrderId = null,
                                activeTargetPrice = null,
                                ocoGroupId = null,
                                isTrailingTargetEnabled = false,
                                trailingTargetActivated = false,
                                trailingTargetPeakPrice = null,
                                trailingTargetExitTrigger = null,
                                updatedAtMillis = nowMillis
                            )
                        )
                    }
                }
            }
        }
        Result.success(Unit)
    }

    suspend fun updatePositionRiskControls(
        positionId: String,
        newSlPrice: BigDecimal?,
        newTargetPrice: BigDecimal?,
        isTslEnabled: Boolean,
        tslMode: TrailMode,
        tslValue: BigDecimal,
        isTrailingTargetEnabled: Boolean,
        trailingTargetMode: TrailMode,
        trailingTargetValue: BigDecimal
    ): Result<Unit> {
        val nowMillis = System.currentTimeMillis()
        val result = executionEngine.withEngineLock {
            var failure: Throwable? = null
            database.withTransaction {
            val pos = positionDao.getById(positionId)
                ?: run {
                    failure = IllegalStateException("Position already closed")
                    return@withTransaction
                }
            val instrument = instrumentDao.getBySymbol(pos.symbol)
            val tickSize = instrument?.tickSize ?: BigDecimal("0.05")
            val currentLtp = instrument?.ltp ?: pos.averageEntryPrice
            val isBuy = pos.side == OrderSide.BUY
            val exitSide = if (isBuy) OrderSide.SELL else OrderSide.BUY

            if (newSlPrice != null && newSlPrice <= BigDecimal.ZERO) {
                failure = IllegalArgumentException("Stop Loss must be greater than zero")
                return@withTransaction
            }
            if (newTargetPrice != null && newTargetPrice <= BigDecimal.ZERO) {
                failure = IllegalArgumentException("Target must be greater than zero")
                return@withTransaction
            }

            val roundedSl = newSlPrice?.let { RiskMath.roundToTick(it.max(tickSize), tickSize) }
            val roundedTarget = newTargetPrice?.let { RiskMath.roundToTick(it.max(tickSize), tickSize) }

            // Only enforce basic directional bracket sanity when BOTH SL & Target are supplied;
            // allow unrestricted adding/modifying of SL or Target on existing positions regardless of tick drift.
            if (roundedSl != null && roundedTarget != null) {
                if (isBuy && roundedSl >= roundedTarget) {
                    failure = IllegalArgumentException(
                        "For a BUY position, Stop Loss (${RiskMath.formatPrice(roundedSl, pos.segment)}) must be lower than Target (${RiskMath.formatPrice(roundedTarget, pos.segment)})"
                    )
                    return@withTransaction
                }
                if (!isBuy && roundedSl <= roundedTarget) {
                    failure = IllegalArgumentException(
                        "For a SELL position, Stop Loss (${RiskMath.formatPrice(roundedSl, pos.segment)}) must be higher than Target (${RiskMath.formatPrice(roundedTarget, pos.segment)})"
                    )
                    return@withTransaction
                }
            }

            // Always ensure protective SL/Target legs have a fresh future expiry horizon so they are NEVER auto-expired while open
            val protectiveExpiryMillis = maxOf(pos.expiresAtMillis, nowMillis + 30L * 86_400_000L)

            val ocoGroupId = if (roundedSl != null && roundedTarget != null) {
                pos.ocoGroupId ?: UUID.randomUUID().toString()
            } else {
                pos.ocoGroupId?.let { ocoLinkDao.deactivate(it) }
                null
            }

            // Update or create/cancel SL leg
            val updatedSlOrderId = when {
                roundedSl != null -> {
                    val existingSl = pos.slOrderId?.let { orderDao.getById(it) }?.takeIf { it.status == OrderStatus.PENDING }
                    val id = existingSl?.id ?: UUID.randomUUID().toString()
                    orderDao.upsert(
                        existingSl?.copy(
                            triggerPrice = roundedSl,
                            expiresAtMillis = protectiveExpiryMillis,
                            validityState = ValidityState.ACTIVE,
                            ocoGroupId = ocoGroupId,
                            attachedTslEnabled = isTslEnabled,
                            attachedTslMode = tslMode,
                            attachedTslValue = tslValue,
                            statusReason = if (isTslEnabled) "Trailing SL Updated" else "SL Updated",
                            updatedAtMillis = nowMillis,
                            lotSize = pos.lotSize
                        ) ?: OrderEntity(
                            id = id,
                            symbol = pos.symbol,
                            segment = pos.segment,
                            instrumentType = pos.instrumentType,
                            side = exitSide,
                            orderType = OrderType.SL_M,
                            productType = pos.productType,
                            quantity = pos.quantity,
                            limitPrice = null,
                            triggerPrice = roundedSl,
                            filledPrice = null,
                            status = OrderStatus.PENDING,
                            validityType = pos.validityType,
                            gttDays = pos.gttDays,
                            expiresAtMillis = protectiveExpiryMillis,
                            validityState = ValidityState.ACTIVE,
                            ocoGroupId = ocoGroupId,
                            parentOrderId = null,
                            legRole = "SL",
                            attachedSlMode = null,
                            attachedSlValue = null,
                            attachedTargetMode = null,
                            attachedTargetValue = null,
                            attachedTslEnabled = isTslEnabled,
                            attachedTslMode = tslMode,
                            attachedTslValue = tslValue,
                            attachedTrailingTargetEnabled = false,
                            attachedTrailingTargetMode = null,
                            attachedTrailingTargetValue = null,
                            statusReason = if (isTslEnabled) "Trailing SL Armed" else "Protective SL",
                            createdAtMillis = nowMillis,
                            updatedAtMillis = nowMillis,
                            lotSize = pos.lotSize,
                            strategyTag = pos.strategyTag,
                            bookId = pos.bookId
                        )
                    )
                    id
                }
                else -> {
                    pos.slOrderId?.let { slId ->
                        orderDao.getById(slId)?.takeIf { it.status == OrderStatus.PENDING }?.let {
                            orderDao.upsert(
                                it.copy(
                                    status = OrderStatus.CANCELLED,
                                    validityState = ValidityState.CANCELLED,
                                    statusReason = "Removed by user",
                                    updatedAtMillis = nowMillis
                                )
                            )
                        }
                    }
                    null
                }
            }

            // Update or create/cancel Target leg
            val updatedTargetOrderId = when {
                roundedTarget != null -> {
                    val existingTgt = pos.targetOrderId?.let { orderDao.getById(it) }?.takeIf { it.status == OrderStatus.PENDING }
                    val id = existingTgt?.id ?: UUID.randomUUID().toString()
                    orderDao.upsert(
                        existingTgt?.copy(
                            triggerPrice = roundedTarget,
                            expiresAtMillis = protectiveExpiryMillis,
                            validityState = ValidityState.ACTIVE,
                            ocoGroupId = ocoGroupId,
                            attachedTrailingTargetEnabled = isTrailingTargetEnabled,
                            attachedTrailingTargetMode = trailingTargetMode,
                            attachedTrailingTargetValue = trailingTargetValue,
                            statusReason = if (isTrailingTargetEnabled) "Trailing Target Updated" else "Target Updated",
                            updatedAtMillis = nowMillis,
                            lotSize = pos.lotSize
                        ) ?: OrderEntity(
                            id = id,
                            symbol = pos.symbol,
                            segment = pos.segment,
                            instrumentType = pos.instrumentType,
                            side = exitSide,
                            orderType = OrderType.TGT_M,
                            productType = pos.productType,
                            quantity = pos.quantity,
                            limitPrice = null,
                            triggerPrice = roundedTarget,
                            filledPrice = null,
                            status = OrderStatus.PENDING,
                            validityType = pos.validityType,
                            gttDays = pos.gttDays,
                            expiresAtMillis = protectiveExpiryMillis,
                            validityState = ValidityState.ACTIVE,
                            ocoGroupId = ocoGroupId,
                            parentOrderId = null,
                            legRole = "TARGET",
                            attachedSlMode = null,
                            attachedSlValue = null,
                            attachedTargetMode = null,
                            attachedTargetValue = null,
                            attachedTslEnabled = false,
                            attachedTslMode = null,
                            attachedTslValue = null,
                            attachedTrailingTargetEnabled = isTrailingTargetEnabled,
                            attachedTrailingTargetMode = trailingTargetMode,
                            attachedTrailingTargetValue = trailingTargetValue,
                            statusReason = if (isTrailingTargetEnabled) "Trailing Target Armed" else "Target Order",
                            createdAtMillis = nowMillis,
                            updatedAtMillis = nowMillis,
                            lotSize = pos.lotSize,
                            strategyTag = pos.strategyTag,
                            bookId = pos.bookId
                        )
                    )
                    id
                }
                else -> {
                    pos.targetOrderId?.let { tgtId ->
                        orderDao.getById(tgtId)?.takeIf { it.status == OrderStatus.PENDING }?.let {
                            orderDao.upsert(
                                it.copy(
                                    status = OrderStatus.CANCELLED,
                                    validityState = ValidityState.CANCELLED,
                                    statusReason = "Removed by user",
                                    updatedAtMillis = nowMillis
                                )
                            )
                        }
                    }
                    null
                }
            }

            if (ocoGroupId != null) {
                ocoLinkDao.upsert(
                    OcoLinkEntity(
                        ocoGroupId = ocoGroupId,
                        positionId = pos.id,
                        slOrderId = updatedSlOrderId,
                        targetOrderId = updatedTargetOrderId,
                        isActive = true
                    )
                )
            }

            val targetChanged = roundedTarget != pos.activeTargetPrice
            val keepTrailingProgress = isTrailingTargetEnabled && roundedTarget != null && !targetChanged

            positionDao.upsert(
                pos.copy(
                    activeSlPrice = roundedSl,
                    activeTargetPrice = roundedTarget,
                    slOrderId = updatedSlOrderId,
                    targetOrderId = updatedTargetOrderId,
                    ocoGroupId = ocoGroupId,
                    isTslEnabled = isTslEnabled && roundedSl != null,
                    tslTrailMode = tslMode,
                    tslTrailValue = tslValue,
                    tslBestPrice = if (roundedSl != null) currentLtp else pos.tslBestPrice,
                    isTrailingTargetEnabled = isTrailingTargetEnabled && roundedTarget != null,
                    trailingTargetTrailMode = trailingTargetMode,
                    trailingTargetTrailValue = trailingTargetValue,
                    trailingTargetActivated = if (keepTrailingProgress) pos.trailingTargetActivated else false,
                    trailingTargetPeakPrice = if (keepTrailingProgress) pos.trailingTargetPeakPrice else null,
                    trailingTargetExitTrigger = if (keepTrailingProgress) pos.trailingTargetExitTrigger else null,
                    expiresAtMillis = protectiveExpiryMillis,
                    updatedAtMillis = nowMillis
                )
            )
        }
            failure?.let { Result.failure(it) } ?: Result.success(Unit)
        }
        if (result.isSuccess) {
            executionEngine.reconcileOpenPosition(positionId, nowMillis)
        }
        return result
    }

    suspend fun convertProductToCarryForward(positionId: String): Result<String> = executionEngine.withEngineLock {
        val nowMillis = System.currentTimeMillis()
        var result: Result<String> = Result.failure(IllegalStateException("Position not found"))
        database.withTransaction {
            val pos = positionDao.getById(positionId) ?: return@withTransaction
            val instrument = instrumentDao.getBySymbol(pos.symbol)
            if (instrument == null || !instrument.supportsCarryForward) {
                result = Result.failure(IllegalStateException("${pos.symbol} does not allow Carry Forward conversion"))
                return@withTransaction
            }
            if (pos.productType == ProductType.CARRY_FORWARD) {
                result = Result.success("Already Carry Forward")
                return@withTransaction
            }

            val oldMargin = ledgerService.computeRequiredMargin(
                ProductType.INTRADAY, pos.averageEntryPrice, pos.quantity, pos.instrumentType
            )
            val newMargin = ledgerService.computeRequiredMargin(
                ProductType.CARRY_FORWARD, pos.averageEntryPrice, pos.quantity, pos.instrumentType
            )
            val extraMarginNeeded = newMargin.subtract(oldMargin).max(BigDecimal.ZERO)
            val account = accountDao.getAccount() ?: SeedData.defaultAccount()
            val isCrypto = pos.segment.isUsdDenominated
            val availableMargin = if (isCrypto) account.cryptoAvailableMargin else account.availableMargin
            if (availableMargin < extraMarginNeeded) {
                result = Result.failure(
                    IllegalStateException(
                        "Need ${RiskMath.formatCurrency(extraMarginNeeded, pos.segment)} extra margin to convert to Carry Forward"
                    )
                )
                return@withTransaction
            }

            // Upgrade DAY validity to GTT 30 days so protective legs persist across sessions
            val newValidityType = if (pos.validityType == ValidityType.DAY) ValidityType.GTT else pos.validityType
            val newGttDays = if (pos.validityType == ValidityType.DAY) 30 else pos.gttDays
            val newExpiry = maxOf(
                pos.expiresAtMillis,
                nowMillis + 30L * 86_400_000L
            )

            positionDao.upsert(
                pos.copy(
                    productType = ProductType.CARRY_FORWARD,
                    validityType = newValidityType,
                    gttDays = newGttDays,
                    expiresAtMillis = newExpiry,
                    updatedAtMillis = nowMillis
                )
            )

            listOfNotNull(pos.slOrderId, pos.targetOrderId).forEach { legId ->
                orderDao.getById(legId)?.takeIf { it.status == OrderStatus.PENDING }?.let { leg ->
                    orderDao.upsert(
                        leg.copy(
                            productType = ProductType.CARRY_FORWARD,
                            validityType = newValidityType,
                            gttDays = if (newValidityType == ValidityType.GTT) newGttDays else leg.gttDays,
                            expiresAtMillis = newExpiry,
                            updatedAtMillis = nowMillis
                        )
                    )
                }
            }

            if (isCrypto) {
                accountDao.updateCryptoBalances(
                    margin = account.cryptoAvailableMargin.subtract(extraMarginNeeded).max(BigDecimal.ZERO),
                    realised = account.cryptoRealisedPnl
                )
            } else {
                accountDao.updateBalances(
                    margin = account.availableMargin.subtract(extraMarginNeeded).max(BigDecimal.ZERO),
                    realised = account.realisedPnl
                )
            }
            result = Result.success("Converted ${pos.symbol} to Carry Forward (${newValidityType.label})")
        }
        result
    }

    suspend fun exitPositionAtMarket(positionId: String): Result<Unit> {
        val pos = positionDao.getById(positionId)
            ?: return Result.failure(IllegalStateException("Position already closed"))
        val ltp = instrumentDao.getBySymbol(pos.symbol)?.ltp ?: pos.averageEntryPrice
        val config = prefsRepository.getConfig()
        ledgerService.closePosition(
            position = pos,
            rawExitPrice = ltp,
            exitReason = ExitReason.MANUAL_EXIT,
            triggeredLegRole = null,
            config = config,
            nowMillis = System.currentTimeMillis()
        )
        notificationManager?.notifyTradeActivity(
            title = "Position Squared Off",
            body = "Closed ${pos.symbol} (${RiskMath.formatQtyWithLots(pos.quantity, pos.lotSize)}) @ ${RiskMath.formatPrice(ltp, pos.segment)}"
        )
        return Result.success(Unit)
    }

    /**
     * Books partial profit/loss on an open position by closing [closeQuantity] units at market LTP,
     * releasing proportional margin, updating pending OCO/SL/Target leg quantities, and recording
     * a TradeJournalEntry for the closed slice.
     */
    suspend fun partialClosePosition(
        positionId: String,
        closeQuantity: Int
    ): Result<String> {
        val nowMillis = System.currentTimeMillis()
        val config = prefsRepository.getConfig()
        var outResult: Result<String> = Result.failure(IllegalStateException("Position not found"))
        var closedFullPos: com.example.data.local.PositionEntity? = null
        var fullExitPrice: BigDecimal? = null

        executionEngine.withEngineLock {
            database.withTransaction {
                val pos = positionDao.getById(positionId) ?: return@withTransaction
                val instrument = instrumentDao.getBySymbol(pos.symbol)
                val ltp = instrument?.ltp ?: pos.averageEntryPrice
                val tickSize = instrument?.tickSize ?: BigDecimal("0.05")
                val lotSize = (instrument?.lotSize ?: pos.lotSize).coerceAtLeast(1)

                if (closeQuantity <= 0) {
                    outResult = Result.failure(IllegalArgumentException("Partial exit quantity must be greater than zero"))
                    return@withTransaction
                }
                if (closeQuantity >= pos.quantity) {
                    closedFullPos = pos
                    fullExitPrice = ltp
                    return@withTransaction
                }
                if (pos.instrumentType != InstrumentType.STOCK && lotSize > 1 && closeQuantity % lotSize != 0) {
                    outResult = Result.failure(IllegalArgumentException("Partial exit must be a multiple of lot size $lotSize"))
                    return@withTransaction
                }

                val exitSide = if (pos.side == OrderSide.BUY) OrderSide.SELL else OrderSide.BUY
                val exitPrice = RiskMath.applySlippage(
                    price = ltp,
                    side = exitSide,
                    slippageBps = config.slippageBps,
                    tickSize = tickSize
                )
                val isLong = pos.side == OrderSide.BUY
                val grossPnl = RiskMath.calculateUnrealisedPnl(
                    entryPrice = pos.averageEntryPrice,
                    ltp = exitPrice,
                    quantity = closeQuantity,
                    isLong = isLong
                )
                val entryTurnover = pos.averageEntryPrice.multiply(BigDecimal(closeQuantity))
                val exitTurnover = exitPrice.multiply(BigDecimal(closeQuantity))
                val exitLegCharges = RiskMath.calculateOrderCharges(
                    segment = pos.segment,
                    instrumentType = pos.instrumentType,
                    productType = pos.productType,
                    side = exitSide,
                    turnover = exitTurnover,
                    flatBrokeragePerOrder = config.flatBrokerage,
                    cryptoFeePercent = config.cryptoFeePercent
                )
                val roundTripCharges = RiskMath.calculateRoundTripCharges(
                    segment = pos.segment,
                    instrumentType = pos.instrumentType,
                    productType = pos.productType,
                    entrySide = pos.side,
                    entryTurnover = entryTurnover,
                    exitTurnover = exitTurnover,
                    flatBrokeragePerOrder = config.flatBrokerage,
                    cryptoFeePercent = config.cryptoFeePercent
                )
                val netPnl = grossPnl.subtract(roundTripCharges.total).setScale(2, java.math.RoundingMode.HALF_UP)
                val remainingQty = pos.quantity - closeQuantity

                orderDao.upsert(
                    OrderEntity(
                        id = UUID.randomUUID().toString(),
                        symbol = pos.symbol,
                        segment = pos.segment,
                        instrumentType = pos.instrumentType,
                        side = exitSide,
                        orderType = OrderType.MARKET,
                        productType = pos.productType,
                        quantity = closeQuantity,
                        limitPrice = null,
                        triggerPrice = null,
                        filledPrice = exitPrice,
                        status = OrderStatus.EXECUTED,
                        validityType = pos.validityType,
                        gttDays = pos.gttDays,
                        expiresAtMillis = pos.expiresAtMillis,
                        validityState = ValidityState.TRIGGERED,
                        ocoGroupId = null,
                        parentOrderId = null,
                        legRole = "PARTIAL_EXIT",
                        attachedSlMode = null,
                        attachedSlValue = null,
                        attachedTargetMode = null,
                        attachedTargetValue = null,
                        attachedTslEnabled = false,
                        attachedTslMode = null,
                        attachedTslValue = null,
                        attachedTrailingTargetEnabled = false,
                        attachedTrailingTargetMode = null,
                        attachedTrailingTargetValue = null,
                        statusReason = "Partial Profit Booked",
                        createdAtMillis = nowMillis,
                        updatedAtMillis = nowMillis,
                        lotSize = lotSize,
                        brokerage = exitLegCharges.brokerage,
                        sttCtt = exitLegCharges.sttCtt,
                        exchangeCharges = exitLegCharges.exchangeCharges,
                        sebiCharges = exitLegCharges.sebiCharges,
                        stampDuty = exitLegCharges.stampDuty,
                        gst = exitLegCharges.gst,
                        totalCharges = exitLegCharges.total,
                        strategyTag = pos.strategyTag,
                        bookId = pos.bookId
                    )
                )

                positionDao.upsert(
                    pos.copy(
                        quantity = remainingQty,
                        lotSize = lotSize,
                        updatedAtMillis = nowMillis
                    )
                )

                listOfNotNull(pos.slOrderId, pos.targetOrderId).forEach { legId ->
                    orderDao.getById(legId)?.takeIf { it.status == OrderStatus.PENDING }?.let { leg ->
                        orderDao.upsert(
                            leg.copy(
                                quantity = remainingQty,
                                lotSize = lotSize,
                                updatedAtMillis = nowMillis
                            )
                        )
                    }
                }

                val account = accountDao.getAccount() ?: SeedData.defaultAccount()
                val releasedMargin = ledgerService.computeRequiredMargin(
                    productType = pos.productType,
                    price = pos.averageEntryPrice,
                    quantity = closeQuantity,
                    instrumentType = pos.instrumentType
                )
                if (pos.segment.isUsdDenominated) {
                    accountDao.updateCryptoBalances(
                        margin = account.cryptoAvailableMargin.add(releasedMargin).add(netPnl).max(BigDecimal.ZERO),
                        realised = account.cryptoRealisedPnl.add(netPnl)
                    )
                } else {
                    accountDao.updateBalances(
                        margin = account.availableMargin.add(releasedMargin).add(netPnl).max(BigDecimal.ZERO),
                        realised = account.realisedPnl.add(netPnl)
                    )
                }

                val autoTags = pos.strategyTag
                    ?.trim()
                    ?.trimStart('#')
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { com.example.data.local.encodeTagsCsv(listOf(it)) }
                    ?: ""

                tradeJournalDao.insert(
                    com.example.data.local.TradeJournalEntity(
                        id = UUID.randomUUID().toString(),
                        symbol = pos.symbol,
                        segment = pos.segment,
                        instrumentType = pos.instrumentType,
                        side = pos.side,
                        productType = pos.productType,
                        quantity = closeQuantity,
                        entryPrice = pos.averageEntryPrice,
                        exitPrice = exitPrice,
                        grossPnl = grossPnl,
                        charges = roundTripCharges.total,
                        netPnl = netPnl,
                        exitReason = ExitReason.MANUAL_EXIT,
                        notes = "Partial Profit Booked (${RiskMath.formatQtyWithLots(closeQuantity, lotSize)})",
                        openedAtMillis = pos.openedAtMillis,
                        closedAtMillis = nowMillis,
                        lotSize = lotSize,
                        brokerage = roundTripCharges.brokerage,
                        sttCtt = roundTripCharges.sttCtt,
                        exchangeCharges = roundTripCharges.exchangeCharges,
                        sebiCharges = roundTripCharges.sebiCharges,
                        stampDuty = roundTripCharges.stampDuty,
                        gst = roundTripCharges.gst,
                        tagsCsv = autoTags,
                        bookId = pos.bookId
                    )
                )

                val pnlSign = if (netPnl >= BigDecimal.ZERO) "+" else ""
                outResult = Result.success(
                    "Booked ${RiskMath.formatQtyWithLots(closeQuantity, lotSize)} ${pos.symbol} ($pnlSign${RiskMath.formatCurrency(netPnl, pos.segment)}) • ${RiskMath.formatQtyWithLots(remainingQty, lotSize)} open"
                )
            }
        }

        val fullPos = closedFullPos
        val exitPx = fullExitPrice
        if (fullPos != null && exitPx != null) {
            ledgerService.closePosition(
                position = fullPos,
                rawExitPrice = exitPx,
                exitReason = ExitReason.MANUAL_EXIT,
                triggeredLegRole = null,
                config = config,
                nowMillis = nowMillis
            )
            outResult = Result.success("Closed full ${fullPos.symbol} (${RiskMath.formatQtyWithLots(fullPos.quantity, fullPos.lotSize)})")
        }

        outResult.getOrNull()?.let { msg ->
            notificationManager?.notifyTradeActivity("Partial Exit Executed", msg)
        }
        return outResult
    }

    /**
     * Enables live Trailing SL on an open position and/or ratchets its stop closer to LTP
     * without ever widening existing risk.
     */
    suspend fun enableOrRatchetTrailingSl(positionId: String): Result<String> {
        val nowMillis = System.currentTimeMillis()
        var outResult: Result<String> = Result.failure(IllegalStateException("Position not found"))
        executionEngine.withEngineLock {
            database.withTransaction {
                val pos = positionDao.getById(positionId) ?: return@withTransaction
                val instrument = instrumentDao.getBySymbol(pos.symbol)
                val ltp = instrument?.ltp ?: pos.averageEntryPrice
                val tickSize = instrument?.tickSize ?: BigDecimal("0.05")
                val isLong = pos.side == OrderSide.BUY

                val bestPrice = if (isLong) {
                    maxOf(pos.tslBestPrice ?: pos.averageEntryPrice, ltp)
                } else {
                    minOf(pos.tslBestPrice ?: pos.averageEntryPrice, ltp)
                }
                val defaultTrail = RiskMath.roundToTick(
                    ltp.multiply(BigDecimal("0.02")).max(tickSize.multiply(BigDecimal("4"))),
                    tickSize
                )
                val trailDist = pos.tslTrailValue.takeIf { it > BigDecimal.ZERO } ?: defaultTrail
                val rawStop = if (isLong) bestPrice.subtract(trailDist) else bestPrice.add(trailDist)
                val safeGuard = if (isLong) ltp.subtract(tickSize) else ltp.add(tickSize)
                val bounded = if (isLong) minOf(rawStop, safeGuard) else maxOf(rawStop, safeGuard)
                val finalSl = RiskMath.roundToTick(
                    pos.activeSlPrice?.let { prevSl ->
                        if (isLong) maxOf(prevSl, bounded) else minOf(prevSl, bounded)
                    } ?: bounded,
                    tickSize
                ).max(tickSize)

                positionDao.upsert(
                    pos.copy(
                        isTslEnabled = true,
                        tslTrailMode = TrailMode.ABSOLUTE,
                        tslTrailValue = trailDist,
                        tslBestPrice = bestPrice,
                        activeSlPrice = finalSl,
                        updatedAtMillis = nowMillis
                    )
                )

                pos.slOrderId?.let { slId ->
                    orderDao.getById(slId)?.takeIf { it.status == OrderStatus.PENDING }?.let { slOrder ->
                        orderDao.upsert(
                            slOrder.copy(
                                triggerPrice = finalSl,
                                statusReason = "Live Trailing SL Ratcheted",
                                updatedAtMillis = nowMillis
                            )
                        )
                    }
                }

                outResult = Result.success(
                    "Live TSL ${RiskMath.formatPrice(finalSl, pos.segment)} armed for ${pos.symbol}"
                )
            }
        }
        return outResult
    }

    /**
     * Modifies a PENDING order (quantity, limitPrice, triggerPrice, attached SL/Target).
     * If the pending order is an SL or TARGET leg linked to an open position, also keeps the position in sync.
     */
    suspend fun modifyPendingOrder(
        orderId: String,
        newQuantity: Int,
        newLimitPrice: BigDecimal?,
        newTriggerPrice: BigDecimal?,
        newAttachedSlValue: BigDecimal? = null,
        newAttachedTargetValue: BigDecimal? = null,
        updateAttachedRisk: Boolean = false
    ): Result<String> {
        val nowMillis = System.currentTimeMillis()
        var reconciledPositionId: String? = null
        val result = executionEngine.withEngineLock {
            var txResult: Result<String> = Result.failure(IllegalStateException("Pending order not found"))
            database.withTransaction {
            val existing = orderDao.getById(orderId) ?: return@withTransaction
            if (existing.status != OrderStatus.PENDING) {
                txResult = Result.failure(IllegalStateException("Only PENDING orders can be modified"))
                return@withTransaction
            }
            val instrument = instrumentDao.getBySymbol(existing.symbol)
            val tickSize = instrument?.tickSize ?: BigDecimal("0.05")
            val lotSize = instrument?.lotSize ?: existing.lotSize.coerceAtLeast(1)

            if (newQuantity <= 0) {
                txResult = Result.failure(IllegalArgumentException("Quantity must be greater than zero"))
                return@withTransaction
            }
            if (existing.instrumentType != InstrumentType.STOCK && lotSize > 1 && newQuantity % lotSize != 0) {
                txResult = Result.failure(IllegalArgumentException("Quantity must be a multiple of lot size $lotSize"))
                return@withTransaction
            }

            val roundedLimit = newLimitPrice?.takeIf { it > BigDecimal.ZERO }?.let { RiskMath.roundToTick(it, tickSize) }
            val roundedTrigger = newTriggerPrice?.takeIf { it > BigDecimal.ZERO }?.let { RiskMath.roundToTick(it, tickSize) }

            // Validate SL/Target bracket integrity against the exact parent position when editing an SL or TARGET leg
            val linkedPosition = if (existing.legRole == "SL" || existing.legRole == "TARGET") {
                positionDao.getBySymbol(existing.symbol)
                    .firstOrNull { it.slOrderId == existing.id || it.targetOrderId == existing.id }
            } else null

            if (linkedPosition != null && roundedTrigger != null) {
                val isBuyPos = linkedPosition.side == OrderSide.BUY
                if (existing.legRole == "SL" && linkedPosition.activeTargetPrice != null) {
                    val tgt = linkedPosition.activeTargetPrice
                    if (isBuyPos && roundedTrigger >= tgt) {
                        txResult = Result.failure(
                            IllegalArgumentException("For BUY ${existing.symbol}, Stop Loss must stay below Target (${RiskMath.formatPrice(tgt, existing.segment)})")
                        )
                        return@withTransaction
                    }
                    if (!isBuyPos && roundedTrigger <= tgt) {
                        txResult = Result.failure(
                            IllegalArgumentException("For SELL ${existing.symbol}, Stop Loss must stay above Target (${RiskMath.formatPrice(tgt, existing.segment)})")
                        )
                        return@withTransaction
                    }
                } else if (existing.legRole == "TARGET" && linkedPosition.activeSlPrice != null) {
                    val sl = linkedPosition.activeSlPrice
                    if (isBuyPos && roundedTrigger <= sl) {
                        txResult = Result.failure(
                            IllegalArgumentException("For BUY ${existing.symbol}, Target must stay above Stop Loss (${RiskMath.formatPrice(sl, existing.segment)})")
                        )
                        return@withTransaction
                    }
                    if (!isBuyPos && roundedTrigger >= sl) {
                        txResult = Result.failure(
                            IllegalArgumentException("For SELL ${existing.symbol}, Target must stay below Stop Loss (${RiskMath.formatPrice(sl, existing.segment)})")
                        )
                        return@withTransaction
                    }
                }
            }

            val resolvedSlValue = if (updateAttachedRisk) newAttachedSlValue else (newAttachedSlValue ?: existing.attachedSlValue)
            val resolvedSlMode = if (updateAttachedRisk) {
                if (newAttachedSlValue != null) existing.attachedSlMode ?: RiskInputMode.PRICE else null
            } else existing.attachedSlMode

            val resolvedTargetValue = if (updateAttachedRisk) newAttachedTargetValue else (newAttachedTargetValue ?: existing.attachedTargetValue)
            val resolvedTargetMode = if (updateAttachedRisk) {
                if (newAttachedTargetValue != null) existing.attachedTargetMode ?: RiskInputMode.PRICE else null
            } else existing.attachedTargetMode

            val config = prefsRepository.getConfig()
            val refPrice = roundedLimit ?: roundedTrigger ?: instrument?.ltp ?: BigDecimal.ONE
            val estCharges = RiskMath.calculateOrderCharges(
                segment = existing.segment,
                instrumentType = existing.instrumentType,
                productType = existing.productType,
                side = existing.side,
                turnover = refPrice.multiply(BigDecimal(newQuantity)),
                flatBrokeragePerOrder = config.flatBrokerage,
                cryptoFeePercent = config.cryptoFeePercent
            )

            val updated = existing.copy(
                quantity = newQuantity,
                limitPrice = roundedLimit,
                triggerPrice = roundedTrigger,
                attachedSlMode = resolvedSlMode,
                attachedSlValue = resolvedSlValue,
                attachedTargetMode = resolvedTargetMode,
                attachedTargetValue = resolvedTargetValue,
                statusReason = "Modified by user",
                updatedAtMillis = nowMillis,
                lotSize = lotSize,
                brokerage = estCharges.brokerage,
                sttCtt = estCharges.sttCtt,
                exchangeCharges = estCharges.exchangeCharges,
                sebiCharges = estCharges.sebiCharges,
                stampDuty = estCharges.stampDuty,
                gst = estCharges.gst,
                totalCharges = estCharges.total
            )
            orderDao.upsert(updated)

            // Keep ONLY the exact linked open position in sync by strict order ID match
            if (linkedPosition != null && roundedTrigger != null) {
                if (linkedPosition.slOrderId == existing.id) {
                    reconciledPositionId = linkedPosition.id
                    positionDao.upsert(
                        linkedPosition.copy(
                            activeSlPrice = roundedTrigger,
                            updatedAtMillis = nowMillis
                        )
                    )
                } else if (linkedPosition.targetOrderId == existing.id) {
                    reconciledPositionId = linkedPosition.id
                    val targetChanged = roundedTrigger != linkedPosition.activeTargetPrice
                    positionDao.upsert(
                        linkedPosition.copy(
                            activeTargetPrice = roundedTrigger,
                            trailingTargetActivated = if (targetChanged) false else linkedPosition.trailingTargetActivated,
                            trailingTargetPeakPrice = if (targetChanged) null else linkedPosition.trailingTargetPeakPrice,
                            trailingTargetExitTrigger = if (targetChanged) null else linkedPosition.trailingTargetExitTrigger,
                            updatedAtMillis = nowMillis
                        )
                    )
                }
            }

            val priceLabel = roundedLimit ?: roundedTrigger
            val msg = "Updated ${existing.symbol} pending order • Qty ${RiskMath.formatQtyWithLots(newQuantity, lotSize)}" +
                (priceLabel?.let { " @ ${RiskMath.formatPrice(it, existing.segment)}" } ?: "")
            txResult = Result.success(msg)
        }
            txResult
        }
        result.getOrNull()?.let { msg ->
            notificationManager?.notifyTradeActivity("Pending Order Updated", msg)
            reconciledPositionId?.let { posId ->
                executionEngine.reconcileOpenPosition(posId, nowMillis)
            }
        }
        return result
    }

    /**
     * Averages (scales into) an open running position with additional quantity at live LTP.
     * Recalculates weighted average entry price, reserves incremental margin, updates linked SL/Target quantities,
     * and records an executed AVERAGE order with itemized brokerage & statutory taxes.
     */
    suspend fun averageRunningPosition(
        positionId: String,
        additionalQuantity: Int
    ): Result<String> = executionEngine.withEngineLock {
        val nowMillis = System.currentTimeMillis()
        val config = prefsRepository.getConfig()
        var result: Result<String> = Result.failure(IllegalStateException("Position not found"))
        database.withTransaction {
            val pos = positionDao.getById(positionId) ?: return@withTransaction
            val instrument = instrumentDao.getBySymbol(pos.symbol)
                ?: run {
                    result = Result.failure(IllegalStateException("Instrument ${pos.symbol} unavailable"))
                    return@withTransaction
                }
            val lotSize = instrument.lotSize.coerceAtLeast(1)
            if (additionalQuantity <= 0) {
                result = Result.failure(IllegalArgumentException("Additional quantity must be greater than zero"))
                return@withTransaction
            }
            if (pos.instrumentType != InstrumentType.STOCK && lotSize > 1 && additionalQuantity % lotSize != 0) {
                result = Result.failure(IllegalArgumentException("Quantity must be a multiple of lot size $lotSize"))
                return@withTransaction
            }

            val fillPrice = RiskMath.applySlippage(
                price = instrument.ltp,
                side = pos.side,
                slippageBps = config.slippageBps,
                tickSize = instrument.tickSize
            )
            val extraMargin = ledgerService.computeRequiredMargin(
                productType = pos.productType,
                price = fillPrice,
                quantity = additionalQuantity,
                instrumentType = pos.instrumentType
            )
            val account = accountDao.getAccount() ?: SeedData.defaultAccount()
            val isCrypto = pos.segment.isUsdDenominated
            val availableMargin = if (isCrypto) account.cryptoAvailableMargin else account.availableMargin
            if (availableMargin < extraMargin) {
                result = Result.failure(
                    IllegalStateException(
                        "Insufficient margin to average: need ${RiskMath.formatCurrency(extraMargin, pos.segment)}, available ${RiskMath.formatCurrency(availableMargin, pos.segment)}"
                    )
                )
                return@withTransaction
            }

            val oldCost = pos.averageEntryPrice.multiply(BigDecimal(pos.quantity))
            val addCost = fillPrice.multiply(BigDecimal(additionalQuantity))
            val newQty = pos.quantity + additionalQuantity
            val newAvg = oldCost.add(addCost).divide(
                BigDecimal(newQty),
                maxOf(instrument.tickSize.scale(), 2),
                java.math.RoundingMode.HALF_UP
            )

            val avgCharges = RiskMath.calculateOrderCharges(
                segment = pos.segment,
                instrumentType = pos.instrumentType,
                productType = pos.productType,
                side = pos.side,
                turnover = addCost,
                flatBrokeragePerOrder = config.flatBrokerage,
                cryptoFeePercent = config.cryptoFeePercent
            )

            // Log executed averaging order
            orderDao.upsert(
                OrderEntity(
                    id = UUID.randomUUID().toString(),
                    symbol = pos.symbol,
                    segment = pos.segment,
                    instrumentType = pos.instrumentType,
                    side = pos.side,
                    orderType = OrderType.MARKET,
                    productType = pos.productType,
                    quantity = additionalQuantity,
                    limitPrice = null,
                    triggerPrice = null,
                    filledPrice = fillPrice,
                    status = OrderStatus.EXECUTED,
                    validityType = pos.validityType,
                    gttDays = pos.gttDays,
                    expiresAtMillis = pos.expiresAtMillis,
                    validityState = ValidityState.TRIGGERED,
                    ocoGroupId = pos.ocoGroupId,
                    parentOrderId = null,
                    legRole = "AVERAGE",
                    attachedSlMode = null,
                    attachedSlValue = null,
                    attachedTargetMode = null,
                    attachedTargetValue = null,
                    attachedTslEnabled = false,
                    attachedTslMode = null,
                    attachedTslValue = null,
                    attachedTrailingTargetEnabled = false,
                    attachedTrailingTargetMode = null,
                    attachedTrailingTargetValue = null,
                    statusReason = "Averaged position • New Avg ${RiskMath.formatPrice(newAvg, pos.segment)}",
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                    lotSize = lotSize,
                    brokerage = avgCharges.brokerage,
                    sttCtt = avgCharges.sttCtt,
                    exchangeCharges = avgCharges.exchangeCharges,
                    sebiCharges = avgCharges.sebiCharges,
                    stampDuty = avgCharges.stampDuty,
                    gst = avgCharges.gst,
                    totalCharges = avgCharges.total,
                    strategyTag = pos.strategyTag,
                    bookId = pos.bookId
                )
            )

            // Update position quantity and weighted average entry price
            positionDao.upsert(
                pos.copy(
                    quantity = newQty,
                    averageEntryPrice = newAvg,
                    lotSize = lotSize,
                    updatedAtMillis = nowMillis
                )
            )

            // Sync linked pending SL & Target orders to the new total quantity and keep protective expiry fresh
            val freshHorizon = maxOf(pos.expiresAtMillis, nowMillis + 30L * 86_400_000L)
            listOfNotNull(pos.slOrderId, pos.targetOrderId).forEach { legId ->
                orderDao.getById(legId)?.takeIf { it.status == OrderStatus.PENDING }?.let { leg ->
                    orderDao.upsert(
                        leg.copy(
                            quantity = newQty,
                            lotSize = lotSize,
                            expiresAtMillis = maxOf(leg.expiresAtMillis, freshHorizon),
                            updatedAtMillis = nowMillis
                        )
                    )
                }
            }

            if (isCrypto) {
                accountDao.updateCryptoBalances(
                    margin = account.cryptoAvailableMargin.subtract(extraMargin).max(BigDecimal.ZERO),
                    realised = account.cryptoRealisedPnl
                )
            } else {
                accountDao.updateBalances(
                    margin = account.availableMargin.subtract(extraMargin).max(BigDecimal.ZERO),
                    realised = account.realisedPnl
                )
            }

            val msg = "Averaged ${pos.symbol}: +${RiskMath.formatQtyWithLots(additionalQuantity, lotSize)} @ ${RiskMath.formatPrice(fillPrice, pos.segment)} → New Avg ${RiskMath.formatPrice(newAvg, pos.segment)}"
            result = Result.success(msg)
        }
        result.getOrNull()?.let { msg ->
            notificationManager?.notifyTradeActivity("Position Averaged", msg)
        }
        result
    }

    suspend fun addCapital(amount: BigDecimal, note: String = "Capital top-up"): Result<String> {
        if (amount <= BigDecimal.ZERO) {
            return Result.failure(IllegalArgumentException("Amount must be greater than zero"))
        }
        val rounded = amount.setScale(2, java.math.RoundingMode.HALF_UP)
        val now = System.currentTimeMillis()
        var newBalance = BigDecimal.ZERO
        database.withTransaction {
            val account = accountDao.getAccount() ?: SeedData.defaultAccount()
            val updatedCapital = account.virtualCapital.add(rounded)
            val updatedMargin = account.availableMargin.add(rounded)
            newBalance = updatedCapital
            accountDao.upsert(
                account.copy(
                    virtualCapital = updatedCapital,
                    availableMargin = updatedMargin
                )
            )
            database.capitalTransactionDao().insert(
                com.example.data.local.CapitalTransactionEntity(
                    id = UUID.randomUUID().toString(),
                    type = com.example.domain.model.CapitalTransactionType.ADD,
                    amount = rounded,
                    balanceAfter = updatedCapital,
                    note = note.ifBlank { "Added virtual funds" },
                    timestampMillis = now
                )
            )
        }
        val msg = "Added ${RiskMath.formatPortfolioInr(rounded)} • Capital now ${RiskMath.formatPortfolioInr(newBalance)}"
        notificationManager?.notifyTradeActivity("Funds Added", msg)
        return Result.success(msg)
    }

    suspend fun reduceCapital(amount: BigDecimal, note: String = "Capital withdrawal"): Result<String> {
        if (amount <= BigDecimal.ZERO) {
            return Result.failure(IllegalArgumentException("Amount must be greater than zero"))
        }
        val rounded = amount.setScale(2, java.math.RoundingMode.HALF_UP)
        val now = System.currentTimeMillis()
        var result: Result<String> = Result.failure(IllegalStateException("Insufficient available margin"))
        database.withTransaction {
            val account = accountDao.getAccount() ?: SeedData.defaultAccount()
            if (rounded > account.availableMargin) {
                result = Result.failure(
                    IllegalStateException("Cannot withdraw more than available free margin (${RiskMath.formatPortfolioInr(account.availableMargin)})")
                )
                return@withTransaction
            }
            val updatedCapital = account.virtualCapital.subtract(rounded).max(BigDecimal.ZERO)
            val updatedMargin = account.availableMargin.subtract(rounded).max(BigDecimal.ZERO)
            accountDao.upsert(
                account.copy(
                    virtualCapital = updatedCapital,
                    availableMargin = updatedMargin
                )
            )
            database.capitalTransactionDao().insert(
                com.example.data.local.CapitalTransactionEntity(
                    id = UUID.randomUUID().toString(),
                    type = com.example.domain.model.CapitalTransactionType.REDUCE,
                    amount = rounded,
                    balanceAfter = updatedCapital,
                    note = note.ifBlank { "Withdrew virtual funds" },
                    timestampMillis = now
                )
            )
            result = Result.success("Reduced ${RiskMath.formatPortfolioInr(rounded)} • Capital now ${RiskMath.formatPortfolioInr(updatedCapital)}")
        }
        result.getOrNull()?.let { msg ->
            notificationManager?.notifyTradeActivity("Funds Reduced", msg)
        }
        return result
    }

    suspend fun addCryptoCapital(amount: BigDecimal, note: String = "Crypto USD top-up"): Result<String> {
        if (amount <= BigDecimal.ZERO) {
            return Result.failure(IllegalArgumentException("Amount must be greater than zero"))
        }
        val rounded = amount.setScale(2, java.math.RoundingMode.HALF_UP)
        val now = System.currentTimeMillis()
        var newBalance = BigDecimal.ZERO
        database.withTransaction {
            val account = accountDao.getAccount() ?: SeedData.defaultAccount()
            val updatedCapital = account.cryptoVirtualCapital.add(rounded)
            val updatedMargin = account.cryptoAvailableMargin.add(rounded)
            newBalance = updatedCapital
            accountDao.upsert(
                account.copy(
                    cryptoVirtualCapital = updatedCapital,
                    cryptoAvailableMargin = updatedMargin
                )
            )
            database.capitalTransactionDao().insert(
                com.example.data.local.CapitalTransactionEntity(
                    id = UUID.randomUUID().toString(),
                    type = com.example.domain.model.CapitalTransactionType.ADD,
                    amount = rounded,
                    balanceAfter = updatedCapital,
                    note = note.ifBlank { "Added virtual USD funds" },
                    timestampMillis = now,
                    currency = "USD"
                )
            )
        }
        val msg = "Added ${RiskMath.formatPortfolioUsd(rounded)} • Crypto Capital now ${RiskMath.formatPortfolioUsd(newBalance)}"
        notificationManager?.notifyTradeActivity("Crypto Funds Added", msg)
        return Result.success(msg)
    }

    suspend fun reduceCryptoCapital(amount: BigDecimal, note: String = "Crypto USD withdrawal"): Result<String> {
        if (amount <= BigDecimal.ZERO) {
            return Result.failure(IllegalArgumentException("Amount must be greater than zero"))
        }
        val rounded = amount.setScale(2, java.math.RoundingMode.HALF_UP)
        val now = System.currentTimeMillis()
        var result: Result<String> = Result.failure(IllegalStateException("Insufficient crypto free margin"))
        database.withTransaction {
            val account = accountDao.getAccount() ?: SeedData.defaultAccount()
            if (rounded > account.cryptoAvailableMargin) {
                result = Result.failure(
                    IllegalStateException("Cannot withdraw more than available Crypto free margin (${RiskMath.formatPortfolioUsd(account.cryptoAvailableMargin)})")
                )
                return@withTransaction
            }
            val updatedCapital = account.cryptoVirtualCapital.subtract(rounded).max(BigDecimal.ZERO)
            val updatedMargin = account.cryptoAvailableMargin.subtract(rounded).max(BigDecimal.ZERO)
            accountDao.upsert(
                account.copy(
                    cryptoVirtualCapital = updatedCapital,
                    cryptoAvailableMargin = updatedMargin
                )
            )
            database.capitalTransactionDao().insert(
                com.example.data.local.CapitalTransactionEntity(
                    id = UUID.randomUUID().toString(),
                    type = com.example.domain.model.CapitalTransactionType.REDUCE,
                    amount = rounded,
                    balanceAfter = updatedCapital,
                    note = note.ifBlank { "Withdrew virtual USD funds" },
                    timestampMillis = now,
                    currency = "USD"
                )
            )
            result = Result.success("Reduced ${RiskMath.formatPortfolioUsd(rounded)} • Crypto Capital now ${RiskMath.formatPortfolioUsd(updatedCapital)}")
        }
        result.getOrNull()?.let { msg ->
            notificationManager?.notifyTradeActivity("Crypto Funds Reduced", msg)
        }
        return result
    }

    suspend fun triggerSimulatedSquareOff(): Int = executionEngine.triggerSimulatedSquareOff()

    suspend fun updateJournalNotes(entryId: String, notes: String) {
        tradeJournalDao.updateNotes(entryId, notes)
    }

    suspend fun updateJournalTags(entryId: String, tags: List<String>) {
        tradeJournalDao.updateTags(entryId, com.example.data.local.encodeTagsCsv(tags))
    }

    suspend fun resetPaperAccount(
        newCapital: BigDecimal = SeedData.INITIAL_CAPITAL,
        newCryptoCapital: BigDecimal = SeedData.INITIAL_CRYPTO_CAPITAL
    ) {
        val targetCapital = newCapital.max(BigDecimal("1000.00")).setScale(2, java.math.RoundingMode.HALF_UP)
        val targetCrypto = newCryptoCapital.max(BigDecimal("100.00")).setScale(2, java.math.RoundingMode.HALF_UP)
        val now = System.currentTimeMillis()
        database.withTransaction {
            positionDao.clearAll()
            orderDao.clearAll()
            ocoLinkDao.clearAll()
            tradeJournalDao.clearAll()
            accountDao.upsert(
                com.example.data.local.AccountStateEntity(
                    id = 1,
                    virtualCapital = targetCapital,
                    availableMargin = targetCapital,
                    realisedPnl = BigDecimal.ZERO,
                    cryptoVirtualCapital = targetCrypto,
                    cryptoAvailableMargin = targetCrypto,
                    cryptoRealisedPnl = BigDecimal.ZERO
                )
            )
            database.capitalTransactionDao().insert(
                com.example.data.local.CapitalTransactionEntity(
                    id = UUID.randomUUID().toString(),
                    type = com.example.domain.model.CapitalTransactionType.RESET,
                    amount = targetCapital,
                    balanceAfter = targetCapital,
                    note = "Paper account reset: India ${RiskMath.formatPortfolioInr(targetCapital)} • Crypto ${RiskMath.formatPortfolioUsd(targetCrypto)}",
                    timestampMillis = now,
                    currency = "INR"
                )
            )
        }
        notificationManager?.notifyTradeActivity(
            title = "Paper Account Reset",
            body = "India ${RiskMath.formatPortfolioInr(targetCapital)} • Crypto ${RiskMath.formatPortfolioUsd(targetCrypto)}"
        )
    }
}
