package com.example.data.pattern

import com.example.data.notifications.TradeNotificationManager
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.CandleAggregator
import com.example.data.signal.SignalUiItem
import com.example.domain.alerts.AlertEvent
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
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.pattern.OptionScalpDetectorShared
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.pattern.WhaleOrderflowDetectorShared
import com.example.domain.signal.MtfConfluenceEvaluator
import com.example.domain.signal.MtfConfluenceStatus
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.AutoTradeSessionWindow
import com.example.domain.strategy.FeedHealthEvaluator
import com.example.domain.strategy.RiskGuardrailEvaluator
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

    private val _isPausedForStaleFeed = MutableStateFlow(false)
    val isPausedForStaleFeed: StateFlow<Boolean> = _isPausedForStaleFeed.asStateFlow()

    private val _globalGuardrailBlockedReason = MutableStateFlow<String?>(null)
    val globalGuardrailBlockedReason: StateFlow<String?> = _globalGuardrailBlockedReason.asStateFlow()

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
            processedSetupIds.clear()
            val cutoff = nowMillis - 24 * 60 * 60 * 1_000L
            lastAutoTradeBySymbol.entries.removeIf { it.value < cutoff }
        }
        if (processedSetupIds.size > 2_000) {
            processedSetupIds.clear()
        }

        val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
        if (instruments.isEmpty()) return
        val account = runCatching { tradingRepository.accountState.first() }.getOrNull() ?: return
        val openPositions = runCatching { tradingRepository.positions.first() }.getOrDefault(emptyList())
        val journalEntries = runCatching { tradingRepository.journalEntries.first() }.getOrDefault(emptyList())
        val guardrailConfig = runCatching { prefsRepository.getRiskGuardrailConfig() }.getOrNull()
            ?: com.example.domain.strategy.RiskGuardrailConfig.DEFAULT

        val overallFeed = FeedHealthEvaluator.evaluateOverall(
            activeFeedType = marketDataRepository.activeFeedType.value,
            connectionStatus = marketDataRepository.liveConnectionStatus.value,
            segmentStatuses = marketDataRepository.segmentStatuses.value,
            riskControlsSuspended = marketDataRepository.riskControlsSuspended.value,
            maxStaleSeconds = config.maxFeedStaleSeconds,
            nowMillis = nowMillis
        )
        _isPausedForStaleFeed.value = config.pauseOnStaleFeed && overallFeed.isStaleForAutoTrade

        var activeAutoCount = openPositions.count { it.strategyTag?.startsWith("AUTO_") == true }
        val targetBook = PaperBook.fromId(config.targetBookId)

        for (setup in batch) {
            if (processedSetupIds.contains(setup.id)) continue
            if (setup.confidenceScore < config.minConfidenceScore) continue

            val tabKey = when {
                setup.patternType == PatternType.LIQUIDITY_DELTA_HTF -> "LIQ_DELTA_HTF"
                WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(setup.patternType) -> "WHALE_FOOTPRINT"
                OptionScalpDetectorShared.isOptionScalpPattern(setup.patternType) -> "OPTION_SCALPER"
                else -> "PATTERN_OTE"
            }
            if (!config.isTabEnabled(tabKey)) continue

            val patternKey = setup.patternType.name
            val shortKey = setup.patternType.shortLabel.uppercase(Locale.US)
            val allowedUpper = config.allowedPatterns.map { it.uppercase(Locale.US) }.toSet()
            if (patternKey !in allowedUpper && shortKey !in allowedUpper) continue

            if (!MarketClock.isExchangeOpenForSignals(setup.segment, nowMillis)) continue

            val strategyTag = "AUTO_${setup.patternType.shortLabel.replace(' ', '_')}"

            // Global daily loss lock across ALL Auto Trade tabs & paper books
            val guardrail = RiskGuardrailEvaluator.evaluate(
                config = guardrailConfig,
                accountState = account,
                journalEntries = journalEntries,
                isUsdBook = setup.segment.isUsdDenominated,
                nowMillis = nowMillis
            )
            if (guardrail.isLocked) {
                val reason = guardrail.primaryReason ?: "Global daily loss lock active"
                _globalGuardrailBlockedReason.value = reason
                _lastActionStatus.value = "Locked: $reason"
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
            } else {
                _globalGuardrailBlockedReason.value = null
            }

            // Stale / disconnected broker feed auto-pause
            if (config.pauseOnStaleFeed) {
                val segFeed = FeedHealthEvaluator.evaluateSegment(
                    segment = setup.segment,
                    activeFeedType = marketDataRepository.activeFeedType.value,
                    connectionStatus = marketDataRepository.liveConnectionStatus.value,
                    segmentStatus = marketDataRepository.segmentStatuses.value[setup.segment],
                    riskControlsSuspended = marketDataRepository.riskControlsSuspended.value,
                    maxStaleSeconds = config.maxFeedStaleSeconds,
                    nowMillis = nowMillis
                )
                if (segFeed.isStaleForAutoTrade) {
                    _isPausedForStaleFeed.value = true
                    val reason = "Paused: ${segFeed.detail}"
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

            if (!setup.entryPrice.isFinite() || !setup.stopLoss.isFinite() || !setup.target1.isFinite() ||
                setup.stopLoss <= 0.0 || setup.target1 <= 0.0
            ) {
                processedSetupIds.add(setup.id)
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

    /**
     * Auto-executes qualifying Active / Quant & Growthvista signals through the shared guardrail pipeline.
     */
    suspend fun autoExecuteSignalItems(
        items: List<SignalUiItem>,
        sourceTabKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.isTabEnabled(sourceTabKey) || items.isEmpty()) return
        for (item in items) {
            val sig = item.signal
            if (item.winProbabilityPercent < config.minConfidenceScore) continue
            executeGenericCandidate(
                candidateId = "sig_${sig.id}",
                symbol = sig.symbol,
                segment = sig.segment,
                isLong = sig.direction == SignalDirection.LONG,
                entryPrice = sig.entryPrice.toDouble(),
                stopLoss = sig.stopLoss.toDouble(),
                target1 = sig.target1.toDouble(),
                confidenceScore = item.winProbabilityPercent,
                isSwing = sig.timeframe.durationMillis >= Timeframe.H1.durationMillis,
                strategyTag = "AUTO_${sourceTabKey}_${sig.strategy.shortLabel.replace(' ', '_')}",
                tabKey = sourceTabKey,
                nowMillis = nowMillis
            )
        }
    }

    /**
     * Auto-executes actionable AMD + POC retest/reclaim setups when enabled for the AMD_POC tab.
     */
    suspend fun autoExecuteAmdPocItems(
        analyses: List<AmdPocAnalysis>,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.isTabEnabled("AMD_POC") || analyses.isEmpty()) return
        for (a in analyses) {
            if (!a.isActionable || a.retestDeltaVetoed) continue
            val dir = a.direction ?: continue
            val entry = a.entryPrice ?: a.currentPrice
            val sl = a.stopLossPrice ?: continue
            val t1 = a.target1Price ?: continue
            if (a.convictionScore < config.minConfidenceScore) continue
            executeGenericCandidate(
                candidateId = "amd_${a.symbol}_${a.stage.name}_${a.rangeEndIndex}",
                symbol = a.symbol,
                segment = a.segment,
                isLong = dir == SignalDirection.LONG,
                entryPrice = entry,
                stopLoss = sl,
                target1 = t1,
                confidenceScore = a.convictionScore,
                isSwing = false,
                strategyTag = "AUTO_AMD_POC",
                tabKey = "AMD_POC",
                nowMillis = nowMillis
            )
        }
    }

    /**
     * Auto-executes triggered MMC (Mirror Market Concept) setups when the MMC auto-trade toggle is enabled.
     */
    suspend fun autoExecuteMmcItems(
        items: List<com.example.domain.analysis.MmcScanItem>,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.isTabEnabled("MMC") || items.isEmpty()) return
        for (item in items) {
            val dir = item.activeDirection ?: continue
            if (item.tradePlan.status.isClosed) continue
            if (item.confluenceScore < config.minConfidenceScore) continue
            executeGenericCandidate(
                candidateId = "mmc_${item.symbol}_${item.mode.name}_${item.tradePlan.entryIndex}",
                symbol = item.symbol,
                segment = item.segment,
                isLong = dir.isLong,
                entryPrice = item.tradePlan.entryPrice,
                stopLoss = item.tradePlan.origSl,
                target1 = item.tradePlan.t1,
                confidenceScore = item.confluenceScore,
                isSwing = item.mode == com.example.domain.analysis.MmcTradingMode.SWING_H1_D1,
                strategyTag = "AUTO_MMC_${item.mode.shortLabel.replace(" ", "_")}",
                tabKey = "MMC",
                nowMillis = nowMillis
            )
        }
    }

    /**
     * Auto-executes Scanner alert rule triggers using a volatility-bounded 1.0% SL / 2.0% target bracket.
     */
    suspend fun autoExecuteAlertEvents(
        events: List<AlertEvent>,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.isTabEnabled("SCANNER") || events.isEmpty()) return
        for (ev in events.take(8)) {
            if ((nowMillis - ev.triggeredAtMillis) > 15 * 60_000L) continue
            val entry = ev.triggeredPrice.toDouble()
            if (entry <= 0.0) continue
            val isLong = ev.suggestedSide == OrderSide.BUY
            val sl = if (isLong) entry * 0.99 else entry * 1.01
            val t1 = if (isLong) entry * 1.02 else entry * 0.98
            executeGenericCandidate(
                candidateId = "alert_${ev.id}",
                symbol = ev.symbol,
                segment = ev.segment,
                isLong = isLong,
                entryPrice = entry,
                stopLoss = sl,
                target1 = t1,
                confidenceScore = config.minConfidenceScore,
                isSwing = ev.timeframe.durationMillis >= Timeframe.H1.durationMillis,
                strategyTag = "AUTO_SCANNER",
                tabKey = "SCANNER",
                nowMillis = nowMillis
            )
        }
    }

    /**
     * Generic candidate payload for F&O Data Dash setups so data/ stays decoupled from ui/.
     */
    data class AutoTradeCandidate(
        val candidateId: String,
        val symbol: String,
        val segment: MarketSegment,
        val isLong: Boolean,
        val entryPrice: Double,
        val stopLoss: Double,
        val target1: Double,
        val confidenceScore: Int,
        val isSwing: Boolean,
        val strategyTag: String
    )

    /**
     * Auto-executes qualifying F&O Data Dash (or other tab) candidates through the shared guardrails.
     */
    suspend fun autoExecuteSetupCandidates(
        candidates: List<AutoTradeCandidate>,
        sourceTabKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.isTabEnabled(sourceTabKey) || candidates.isEmpty()) return
        for (c in candidates) {
            if (c.confidenceScore < config.minConfidenceScore) continue
            executeGenericCandidate(
                candidateId = c.candidateId,
                symbol = c.symbol,
                segment = c.segment,
                isLong = c.isLong,
                entryPrice = c.entryPrice,
                stopLoss = c.stopLoss,
                target1 = c.target1,
                confidenceScore = c.confidenceScore,
                isSwing = c.isSwing,
                strategyTag = c.strategyTag,
                tabKey = sourceTabKey,
                nowMillis = nowMillis
            )
        }
    }

    private suspend fun executeGenericCandidate(
        candidateId: String,
        symbol: String,
        segment: MarketSegment,
        isLong: Boolean,
        entryPrice: Double,
        stopLoss: Double,
        target1: Double,
        confidenceScore: Int,
        isSwing: Boolean,
        strategyTag: String,
        tabKey: String,
        nowMillis: Long
    ) {
        if (processedSetupIds.contains(candidateId)) return
        val config = prefsRepository.getAutoPaperTradeConfig().sanitized()
        if (!config.isTabEnabled(tabKey)) return
        if (!MarketClock.isExchangeOpenForSignals(segment, nowMillis)) return

        val todayIst = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).toLocalDate()
        if (todayIst != lastAutoDateIst) {
            lastAutoDateIst = todayIst
            autoTradesTodayCount = 0
        }
        val isContinuous = segment == MarketSegment.CRYPTO || segment == MarketSegment.FOREX
        if (!isWithinSessionWindow(config.sessionWindow, isContinuous, nowMillis)) return
        if (autoTradesTodayCount >= config.maxAutoTradesPerDay) return

        if (config.perSymbolCooldownMinutes > 0) {
            val lastSymMs = lastAutoTradeBySymbol[symbol.uppercase(Locale.US)]
            val cooldownMs = config.perSymbolCooldownMinutes * 60_000L
            if (lastSymMs != null && (nowMillis - lastSymMs) < cooldownMs) return
        }

        val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
        val inst = instruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) } ?: return
        val account = runCatching { tradingRepository.accountState.first() }.getOrNull() ?: return
        val openPositions = runCatching { tradingRepository.positions.first() }.getOrDefault(emptyList())
        val journalEntries = runCatching { tradingRepository.journalEntries.first() }.getOrDefault(emptyList())
        val guardrailConfig = runCatching { prefsRepository.getRiskGuardrailConfig() }.getOrNull()
            ?: com.example.domain.strategy.RiskGuardrailConfig.DEFAULT

        val guardrail = RiskGuardrailEvaluator.evaluate(
            config = guardrailConfig,
            accountState = account,
            journalEntries = journalEntries,
            isUsdBook = inst.segment.isUsdDenominated,
            nowMillis = nowMillis
        )
        if (guardrail.isLocked) {
            val reason = guardrail.primaryReason ?: "Global daily loss lock active"
            _globalGuardrailBlockedReason.value = reason
            _lastActionStatus.value = "Locked: $reason"
            appendLog(
                AutoTradeExecutionLog(
                    id = "autolog_${nowMillis}_$candidateId",
                    timestampMillis = nowMillis,
                    symbol = inst.symbol,
                    direction = if (isLong) "BUY" else "SELL",
                    quantity = 0,
                    triggerPrice = entryPrice,
                    slippageBps = 0.0,
                    status = AutoTradeStatus.BLOCKED,
                    reason = reason,
                    strategyTag = strategyTag
                )
            )
            return
        } else {
            _globalGuardrailBlockedReason.value = null
        }

        if (config.pauseOnStaleFeed) {
            val segFeed = FeedHealthEvaluator.evaluateSegment(
                segment = inst.segment,
                activeFeedType = marketDataRepository.activeFeedType.value,
                connectionStatus = marketDataRepository.liveConnectionStatus.value,
                segmentStatus = marketDataRepository.segmentStatuses.value[inst.segment],
                riskControlsSuspended = marketDataRepository.riskControlsSuspended.value,
                maxStaleSeconds = config.maxFeedStaleSeconds,
                nowMillis = nowMillis
            )
            if (segFeed.isStaleForAutoTrade) {
                _isPausedForStaleFeed.value = true
                val reason = "Paused: ${segFeed.detail}"
                _lastActionStatus.value = reason
                appendLog(
                    AutoTradeExecutionLog(
                        id = "autolog_${nowMillis}_$candidateId",
                        timestampMillis = nowMillis,
                        symbol = inst.symbol,
                        direction = if (isLong) "BUY" else "SELL",
                        quantity = 0,
                        triggerPrice = entryPrice,
                        slippageBps = 0.0,
                        status = AutoTradeStatus.SKIPPED,
                        reason = reason,
                        strategyTag = strategyTag
                    )
                )
                return
            } else {
                _isPausedForStaleFeed.value = false
            }
        }

        val activeAutoCount = openPositions.count { it.strategyTag?.startsWith("AUTO_") == true }
        if (activeAutoCount >= config.maxConcurrentAutoTrades) return
        if (openPositions.any { it.symbol.equals(inst.symbol, ignoreCase = true) }) {
            processedSetupIds.add(candidateId)
            return
        }

        if (config.requireMtfConfluence) {
            val mtf = MtfConfluenceEvaluator.evaluateForSymbol(
                directionIsLong = isLong,
                candlesByTimeframe = candleAggregator.getCandles(inst.symbol, includeInProgress = false)
            )
            if (mtf.status != MtfConfluenceStatus.ALIGNED) return
        }

        val capital = if (inst.segment.isUsdDenominated) account.cryptoVirtualCapital.toDouble() else account.virtualCapital.toDouble()
        val qty = AdvancedIndicators.positionSizeForRisk(
            capital = capital,
            riskPercent = config.riskPerTradePercent,
            entry = entryPrice,
            stopLoss = stopLoss,
            lotSize = inst.lotSize
        )
        if (qty <= 0) {
            processedSetupIds.add(candidateId)
            return
        }

        if (!entryPrice.isFinite() || !stopLoss.isFinite() || !target1.isFinite() ||
            stopLoss <= 0.0 || target1 <= 0.0
        ) {
            processedSetupIds.add(candidateId)
            return
        }
        val scale = if (entryPrice < 10.0) 4 else 2
        val targetBook = PaperBook.fromId(config.targetBookId)
        val req = OrderPlacementRequest(
            symbol = inst.symbol,
            side = if (isLong) OrderSide.BUY else OrderSide.SELL,
            orderType = OrderType.MARKET,
            productType = if (isSwing && inst.supportsCarryForward) ProductType.CARRY_FORWARD else ProductType.INTRADAY,
            quantity = qty,
            slEnabled = true,
            slMode = RiskInputMode.PRICE,
            slValue = BigDecimal.valueOf(stopLoss).setScale(scale, RoundingMode.HALF_UP),
            targetEnabled = true,
            targetMode = RiskInputMode.PRICE,
            targetValue = BigDecimal.valueOf(target1).setScale(scale, RoundingMode.HALF_UP),
            validityType = ValidityType.DAY,
            strategyTag = strategyTag,
            bookId = targetBook.id
        )
        val liveLtp = inst.ltp.toDouble().takeIf { it > 0.0 } ?: entryPrice
        val slipBps = if (entryPrice > 0.0) (kotlin.math.abs(liveLtp - entryPrice) / entryPrice) * 10_000.0 else 0.0

        processedSetupIds.add(candidateId)
        if (config.dryRunOnly) {
            val msg = "DRY-RUN [$tabKey] ${req.side.name} $qty ${inst.symbol} (${targetBook.shortLabel})"
            _lastActionStatus.value = msg
            appendLog(
                AutoTradeExecutionLog(
                    id = "autolog_${nowMillis}_$candidateId",
                    timestampMillis = nowMillis,
                    symbol = inst.symbol,
                    direction = req.side.name,
                    quantity = qty,
                    triggerPrice = liveLtp,
                    slippageBps = slipBps,
                    status = AutoTradeStatus.SKIPPED,
                    reason = msg,
                    strategyTag = strategyTag
                )
            )
            return
        }

        val result = tradingRepository.placeOrder(req)
        result.onSuccess {
            autoTradesTodayCount++
            lastAutoTradeBySymbol[inst.symbol.uppercase(Locale.US)] = nowMillis
            _autoPlacedCount.value = _autoPlacedCount.value + 1
            val msg = "Auto [$tabKey] ${req.side.name} $qty ${inst.symbol} (${targetBook.shortLabel})"
            _lastActionStatus.value = msg
            appendLog(
                AutoTradeExecutionLog(
                    id = "autolog_${nowMillis}_$candidateId",
                    timestampMillis = nowMillis,
                    symbol = inst.symbol,
                    direction = req.side.name,
                    quantity = qty,
                    triggerPrice = liveLtp,
                    slippageBps = slipBps,
                    status = AutoTradeStatus.EXECUTED,
                    reason = "Filled (${targetBook.shortLabel}) SL ${req.slValue} · Tgt ${req.targetValue} · Conf $confidenceScore%",
                    strategyTag = strategyTag
                )
            )
            runCatching {
                notificationManager.notifyTradeActivity(
                    title = msg,
                    body = "SL ${req.slValue} · Target ${req.targetValue} · Conf $confidenceScore%",
                    cueEvent = AudioCueEvent.HIGH_PROB_SIGNAL
                )
            }
        }.onFailure { err ->
            val reason = err.message ?: "rejected"
            _lastActionStatus.value = "Auto blocked ${inst.symbol}: $reason"
            appendLog(
                AutoTradeExecutionLog(
                    id = "autolog_${nowMillis}_$candidateId",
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
