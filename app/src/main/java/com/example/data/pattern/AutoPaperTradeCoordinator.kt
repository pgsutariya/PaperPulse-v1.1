package com.example.data.pattern

import com.example.data.notifications.TradeNotificationManager
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.CandleAggregator
import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.audio.AudioCueEvent
import com.example.domain.engine.MarketClock
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderType
import com.example.domain.model.PaperBook
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.ValidityType
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.MtfConfluenceEvaluator
import com.example.domain.signal.MtfConfluenceStatus
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.AutoTradeSessionWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class AutoTradeStatus(val label: String) {
    EXECUTED("FILLED"),
    SKIPPED("SKIPPED"),
    BLOCKED("BLOCKED")
}

data class AutoTradeExecutionLog(
    val id: String,
    val timestampMillis: Long,
    val symbol: String,
    val direction: String,
    val quantity: Int,
    val triggerPrice: Double,
    val slippageBps: Double,
    val status: AutoTradeStatus,
    val reason: String,
    val strategyTag: String
)

/**
 * Listens to live [PatternSignalService.emittedBatches] and automatically places risk-sized,
 * bracket-protected paper orders when Auto Paper-Trade mode is explicitly enabled by the user.
 * Honors all daily risk guardrails inside [TradingRepository.placeOrder] and records bounded
 * execution logs with simulated slippage bps sensitivity.
 */
@Singleton
class AutoPaperTradeCoordinator @Inject constructor(
    private val patternSignalService: PatternSignalService,
    private val candleAggregator: CandleAggregator,
    private val prefsRepository: TradingPreferencesRepository,
    private val tradingRepository: TradingRepository,
    private val marketDataRepository: MarketDataRepository,
    private val notificationManager: TradeNotificationManager,
    private val appScope: CoroutineScope
) {
    private val processedSetupIds = ConcurrentHashMap.newKeySet<String>()
    private val lastAutoTradeBySymbol = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastAutoDateIst: LocalDate = MarketClock.currentIstDate()
    @Volatile
    private var autoTradesTodayCount: Int = 0

    private val _lastActionStatus = MutableStateFlow<String?>("Auto paper-trade OFF")
    val lastActionStatus: StateFlow<String?> = _lastActionStatus.asStateFlow()

    private val _autoPlacedCount = MutableStateFlow(0)
    val autoPlacedCount: StateFlow<Int> = _autoPlacedCount.asStateFlow()

    private val _executionLogs = MutableStateFlow<List<AutoTradeExecutionLog>>(emptyList())
    val executionLogs: StateFlow<List<AutoTradeExecutionLog>> = _executionLogs.asStateFlow()

    private val subscriptionJob: Job = appScope.launch(Dispatchers.Default) {
        patternSignalService.emittedBatches.collect { batch ->
            if (batch.isNotEmpty()) {
                processBatch(batch)
            }
        }
    }

    fun ensureStarted(): Boolean = subscriptionJob.isActive

    private fun appendLog(entry: AutoTradeExecutionLog) {
        val current = _executionLogs.value
        _executionLogs.value = (listOf(entry) + current).take(MAX_EXECUTION_LOGS)
    }

    internal suspend fun processBatch(
        batch: List<PatternSignal>,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.enabled) {
            _lastActionStatus.value = "Auto paper-trade OFF"
            return
        }

        val todayIst = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).toLocalDate()
        if (todayIst != lastAutoDateIst) {
            lastAutoDateIst = todayIst
            autoTradesTodayCount = 0
        }

        val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
        if (instruments.isEmpty()) return
        val account = runCatching { tradingRepository.accountState.first() }.getOrNull() ?: return
        val openPositions = runCatching { tradingRepository.positions.first() }.getOrDefault(emptyList())

        var activeAutoCount = openPositions.count { it.strategyTag?.startsWith("AUTO_") == true }
        val targetBook = PaperBook.fromId(config.targetBookId)

        for (setup in batch) {
            if (processedSetupIds.contains(setup.id)) continue
            if (setup.confidenceScore < config.minConfidenceScore) continue

            val patternKey = setup.patternType.name
            val shortKey = setup.patternType.shortLabel.uppercase(Locale.US)
            val allowedUpper = config.allowedPatterns.map { it.uppercase(Locale.US) }.toSet()
            if (patternKey !in allowedUpper && shortKey !in allowedUpper) continue

            if (!MarketClock.isExchangeOpenForSignals(setup.segment, nowMillis)) continue

            val strategyTag = "AUTO_${setup.patternType.shortLabel.replace(' ', '_')}"

            val isContinuousSegment = setup.segment == MarketSegment.CRYPTO || setup.segment == MarketSegment.FOREX
            if (!isWithinSessionWindow(config.sessionWindow, isContinuousSegment, nowMillis)) {
                val reason = "Auto skip ${setup.symbol}: outside ${config.sessionWindow.label}"
                _lastActionStatus.value = reason
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = setup.symbol,
                        direction = setup.side.name,
                        quantity = 0,
                        triggerPrice = setup.entryPrice,
                        slippageBps = 0.0,
                        status = AutoTradeStatus.SKIPPED,
                        reason = reason,
                        strategyTag = strategyTag
                    )
                )
                continue
            }

            if (autoTradesTodayCount >= config.maxAutoTradesPerDay) {
                val reason = "Daily auto limit reached ($autoTradesTodayCount/${config.maxAutoTradesPerDay})"
                _lastActionStatus.value = reason
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = setup.symbol,
                        direction = setup.side.name,
                        quantity = 0,
                        triggerPrice = setup.entryPrice,
                        slippageBps = 0.0,
                        status = AutoTradeStatus.BLOCKED,
                        reason = reason,
                        strategyTag = strategyTag
                    )
                )
                break
            }

            if (config.perSymbolCooldownMinutes > 0) {
                val lastSymMs = lastAutoTradeBySymbol[setup.symbol.uppercase(Locale.US)]
                val cooldownMs = config.perSymbolCooldownMinutes * 60_000L
                if (lastSymMs != null && (nowMillis - lastSymMs) < cooldownMs) {
                    val minsLeft = ((cooldownMs - (nowMillis - lastSymMs)) / 60_000L).coerceAtLeast(1L)
                    val reason = "Symbol cooldown ${setup.symbol} (${minsLeft}m left)"
                    _lastActionStatus.value = reason
                    appendLog(
                        AutoTradeExecutionLog(
                            id = "autolog_${nowMillis}_${setup.id}",
                            timestampMillis = nowMillis,
                            symbol = setup.symbol,
                            direction = setup.side.name,
                            quantity = 0,
                            triggerPrice = setup.entryPrice,
                            slippageBps = 0.0,
                            status = AutoTradeStatus.SKIPPED,
                            reason = reason,
                            strategyTag = strategyTag
                        )
                    )
                    continue
                }
            }

            if (activeAutoCount >= config.maxConcurrentAutoTrades) {
                val reason = "Auto cap reached ($activeAutoCount/${config.maxConcurrentAutoTrades} open)"
                _lastActionStatus.value = reason
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = setup.symbol,
                        direction = setup.side.name,
                        quantity = 0,
                        triggerPrice = setup.entryPrice,
                        slippageBps = 0.0,
                        status = AutoTradeStatus.SKIPPED,
                        reason = reason,
                        strategyTag = strategyTag
                    )
                )
                break
            }

            if (openPositions.any { it.symbol.equals(setup.symbol, ignoreCase = true) }) {
                processedSetupIds.add(setup.id)
                continue
            }

            if (config.requireMtfConfluence) {
                val mtf = MtfConfluenceEvaluator.evaluateForSymbol(
                    directionIsLong = setup.side == TradeSide.LONG,
                    candlesByTimeframe = candleAggregator.getCandles(setup.symbol, includeInProgress = false)
                )
                if (mtf.status != MtfConfluenceStatus.ALIGNED) {
                    val reason = "Auto skip ${setup.symbol}: ${mtf.label}"
                    _lastActionStatus.value = reason
                    appendLog(
                        AutoTradeExecutionLog(
                            id = "autolog_${nowMillis}_${setup.id}",
                            timestampMillis = nowMillis,
                            symbol = setup.symbol,
                            direction = setup.side.name,
                            quantity = 0,
                            triggerPrice = setup.entryPrice,
                            slippageBps = 0.0,
                            status = AutoTradeStatus.SKIPPED,
                            reason = reason,
                            strategyTag = strategyTag
                        )
                    )
                    continue
                }
            }

            val inst = instruments.firstOrNull { it.symbol.equals(setup.symbol, ignoreCase = true) } ?: continue
            val capital = if (inst.segment.isUsdDenominated) {
                account.cryptoVirtualCapital.toDouble()
            } else {
                account.virtualCapital.toDouble()
            }
            val liveLtp = inst.ltp.toDouble().takeIf { it > 0.0 } ?: setup.entryPrice
            val slipBps = if (setup.entryPrice > 0.0) {
                (kotlin.math.abs(liveLtp - setup.entryPrice) / setup.entryPrice) * 10_000.0
            } else 0.0

            val qty = AdvancedIndicators.positionSizeForRisk(
                capital = capital,
                riskPercent = config.riskPerTradePercent,
                entry = setup.entryPrice,
                stopLoss = setup.stopLoss,
                lotSize = inst.lotSize
            )
            if (qty <= 0) {
                val reason = "Auto skip ${setup.symbol}: SL risk > ${config.riskPerTradePercent}% budget"
                _lastActionStatus.value = reason
                processedSetupIds.add(setup.id)
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = inst.symbol,
                        direction = setup.side.name,
                        quantity = 0,
                        triggerPrice = setup.entryPrice,
                        slippageBps = slipBps,
                        status = AutoTradeStatus.SKIPPED,
                        reason = reason,
                        strategyTag = strategyTag
                    )
                )
                continue
            }

            val scale = if (setup.entryPrice < 10.0) 4 else 2
            val product = if (setup.timeframe.durationMillis >= Timeframe.H1.durationMillis && inst.supportsCarryForward) {
                ProductType.CARRY_FORWARD
            } else {
                ProductType.INTRADAY
            }
            val req = OrderPlacementRequest(
                symbol = inst.symbol,
                side = if (setup.side == TradeSide.LONG) OrderSide.BUY else OrderSide.SELL,
                orderType = OrderType.MARKET,
                productType = product,
                quantity = qty,
                slEnabled = true,
                slMode = RiskInputMode.PRICE,
                slValue = BigDecimal.valueOf(setup.stopLoss).setScale(scale, RoundingMode.HALF_UP),
                targetEnabled = true,
                targetMode = RiskInputMode.PRICE,
                targetValue = BigDecimal.valueOf(setup.target1).setScale(scale, RoundingMode.HALF_UP),
                validityType = ValidityType.DAY,
                strategyTag = strategyTag,
                bookId = targetBook.id
            )

            if (config.dryRunOnly) {
                processedSetupIds.add(setup.id)
                val dryMsg = "DRY-RUN ${req.side.name} $qty ${inst.symbol} (${targetBook.shortLabel}) SL ${req.slValue} Tgt ${req.targetValue}"
                _lastActionStatus.value = dryMsg
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = inst.symbol,
                        direction = req.side.name,
                        quantity = qty,
                        triggerPrice = liveLtp,
                        slippageBps = slipBps,
                        status = AutoTradeStatus.SKIPPED,
                        reason = dryMsg,
                        strategyTag = strategyTag
                    )
                )
                continue
            }

            val result = tradingRepository.placeOrder(req)
            processedSetupIds.add(setup.id)
            result.onSuccess {
                activeAutoCount++
                autoTradesTodayCount++
                lastAutoTradeBySymbol[inst.symbol.uppercase(Locale.US)] = nowMillis
                _autoPlacedCount.value = _autoPlacedCount.value + 1
                val msg = "Auto ${req.side.name} $qty ${inst.symbol} (${targetBook.shortLabel})"
                _lastActionStatus.value = msg
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = inst.symbol,
                        direction = req.side.name,
                        quantity = qty,
                        triggerPrice = liveLtp,
                        slippageBps = slipBps,
                        status = AutoTradeStatus.EXECUTED,
                        reason = "Filled (${targetBook.shortLabel}) SL ${req.slValue} · Tgt ${req.targetValue} · Conf ${setup.confidenceScore}%",
                        strategyTag = strategyTag
                    )
                )
                runCatching {
                    notificationManager.notifyTradeActivity(
                        title = msg,
                        body = "SL ${req.slValue} · Target ${req.targetValue} · Conf ${setup.confidenceScore}%",
                        cueEvent = AudioCueEvent.HIGH_PROB_SIGNAL
                    )
                }
            }.onFailure { err ->
                val reason = err.message ?: "rejected"
                _lastActionStatus.value = "Auto blocked ${inst.symbol}: $reason"
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_${setup.id}",
                        timestampMillis = nowMillis,
                        symbol = inst.symbol,
                        direction = req.side.name,
                        quantity = qty,
                        triggerPrice = liveLtp,
                        slippageBps = slipBps,
                        status = AutoTradeStatus.BLOCKED,
                        reason = reason,
                        strategyTag = strategyTag
                    )
                )
            }
        }
    }

    private fun isWithinSessionWindow(
        window: AutoTradeSessionWindow,
        is24x7: Boolean,
        nowMillis: Long
    ): Boolean {
        if (window == AutoTradeSessionWindow.ALL || is24x7) return true
        val istTime = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).toLocalTime()
        return when (window) {
            AutoTradeSessionWindow.ALL -> true
            AutoTradeSessionWindow.OPENING_DRIVE ->
                !istTime.isBefore(LocalTime.of(9, 20)) && !istTime.isAfter(LocalTime.of(11, 30))
            AutoTradeSessionWindow.POWER_HOUR ->
                !istTime.isBefore(LocalTime.of(13, 30)) && !istTime.isAfter(LocalTime.of(15, 15))
        }
    }

    companion object {
        private const val MAX_EXECUTION_LOGS = 40
    }
}
