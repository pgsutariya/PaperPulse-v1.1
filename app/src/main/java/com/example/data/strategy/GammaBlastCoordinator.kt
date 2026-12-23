package com.example.data.strategy

import com.example.data.notifications.TradeNotificationManager
import com.example.data.preferences.GammaBlastBookStore
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.data.workspace.WorkspaceRepository
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.options.BlastAssetClass
import com.example.domain.options.BlastAssetRegistry
import com.example.domain.options.ChainGreeksEngine
import com.example.domain.options.HybridExecutionRouter
import com.example.domain.options.IndexContractRegistry
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.FeedHealthEvaluator
import com.example.domain.strategy.GammaBlastEngine
import com.example.domain.strategy.GammaBlastMarketInput
import com.example.domain.strategy.GammaBlastReadiness
import com.example.domain.strategy.GammaBlastSyncResult
import com.example.domain.strategy.GammaBlastTradeStatus
import com.example.domain.strategy.RiskGuardrailEvaluator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.util.ArrayDeque
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max

/**
 * Shared singleton coordinator for Gamma Blast & OI Squeeze live evaluation, 15-minute
 * rolling IV/OI ring buffer, global daily loss-lock & stale-feed auto-pause, background sync,
 * and push alerts. Mirrors [MicroSlCoordinator].
 */
@Singleton
class GammaBlastCoordinator @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val signalRepository: SignalRepository,
    private val gammaBlastBookStore: GammaBlastBookStore,
    private val prefsRepository: TradingPreferencesRepository,
    private val notificationManager: TradeNotificationManager,
    private val workspaceRepository: WorkspaceRepository
) {
    private val syncMutex = Mutex()
    private var lastBackgroundSyncMs: Long = 0L

    /**
     * Live instruments belonging strictly to the user's currently active Watchlist
     * (via [WorkspaceRepository.activeWatchlistItems]), NOT the entire Room seed catalog.
     * When the user removes stocks from their Watchlist, this immediately drops them so
     * Blast Stocks falls back cleanly to the Nifty 50 list.
     */
    val watchlistInstruments: Flow<List<Instrument>>
        get() = combine(
            marketDataRepository.instruments,
            workspaceRepository.activeWatchlistItems
        ) { allInstruments, activeItems ->
            val allowed = activeItems
                .map { it.symbol.trim().uppercase(Locale.US) }
                .toSet()
            if (allowed.isEmpty()) emptyList()
            else allInstruments.filter { it.symbol.trim().uppercase(Locale.US) in allowed }
        }

    private data class SnapshotPoint(
        val timestampMs: Long,
        val atmIvDecimal: Double,
        val vix: Double,
        val putCallSkewPct: Double,
        val skew25dPct: Double,
        val butterfly25dPct: Double,
        val callOi: Long,
        val putOi: Long,
        val otmCallOi: Long
    )

    private data class RollingDiff(
        val ivChange15mPct: Double,
        val vixChange15mPct: Double,
        val volOfVolPct: Double,
        val skewChange15mPct: Double,
        val butterflyChangePct: Double,
        val butterflyZScore: Double,
        val skewZScore: Double,
        val skewZeroCross: Boolean,
        val otmCallAccumPct: Double,
        val callUnwind: Boolean,
        val putUnwind: Boolean,
        val oiUnwindPct: Double
    )

    // Lightweight in-memory 25-minute rolling buffer per symbol for dIV, dVIX, dSkew, butterfly, vol-of-vol & OI unwinding
    private val rollingHistory: MutableMap<String, ArrayDeque<SnapshotPoint>> = mutableMapOf()

    data class SyncOutcome(
        val input: GammaBlastMarketInput,
        val badge: String,
        val result: GammaBlastSyncResult
    )

    suspend fun syncBackgroundIfEnabled(
        nowMillis: Long = System.currentTimeMillis(),
        cooldownMs: Long = 60_000L
    ): Int {
        if (nowMillis - lastBackgroundSyncMs < cooldownMs) return 0
        val book = runCatching { gammaBlastBookStore.bookFlow.first() }.getOrNull() ?: return 0
        val hasOpen = book.trades.any { it.status == GammaBlastTradeStatus.OPEN }
        val autoCfg = runCatching { prefsRepository.getAutoPaperTradeConfig() }.getOrNull()
        val shouldEnterNew = book.autoSyncEnabled || (autoCfg?.isTabEnabled("GAMMA_BLAST") == true)
        if (!shouldEnterNew && !hasOpen) return 0

        val ist = ZonedDateTime.now(GammaBlastEngine.IST_ZONE)
        val hhmm = ist.hour * 100 + ist.minute
        // Broadened for Phase 2 all-day regimes (Vega, Vanna, OI Squeeze, Gamma Squeeze, Skew Flip)
        if (!hasOpen && (hhmm < 930 || hhmm > 1520)) return 0
        if (hhmm > 1530 && !hasOpen) return 0

        lastBackgroundSyncMs = nowMillis
        val liveWatchlist = runCatching { watchlistInstruments.first() }.getOrDefault(emptyList())
        val openSymbols = book.trades
            .filter { it.status == GammaBlastTradeStatus.OPEN }
            .map { it.symbol.uppercase(Locale.US) }
        val watchlistTargets = if (shouldEnterNew) {
            BlastAssetClass.entries
                .flatMap { cls -> BlastAssetRegistry.resolveUniverseFor(cls, liveWatchlist).specs.take(2) }
                .filter { BlastAssetRegistry.isInSession(it, ist) }
                .map { it.symbol }
        } else emptyList()
        val scanSymbols = (openSymbols + watchlistTargets).distinct().take(10)
        var events = 0
        for (sym in scanSymbols) {
            val outcome = runCatching {
                syncSymbol(sym, ignoreWindowFilter = false, fromBackground = true)
            }.getOrNull()
            if (outcome?.result?.event != null) events++
        }
        return events
    }

    suspend fun syncSymbol(
        symbol: String,
        ignoreWindowFilter: Boolean = false,
        fromBackground: Boolean = false
    ): SyncOutcome = syncMutex.withLock {
        val (input, badge) = buildMarketInput(symbol)
        val book = gammaBlastBookStore.bookFlow.first()
        val nowIst = ZonedDateTime.now(GammaBlastEngine.IST_ZONE)
        val hasOpenForSymbol = book.trades.any {
            it.status == GammaBlastTradeStatus.OPEN && it.symbol.equals(symbol, ignoreCase = true)
        }

        val autoCfg = runCatching { prefsRepository.getAutoPaperTradeConfig() }.getOrNull()
        val guardrailCfg = runCatching { prefsRepository.getRiskGuardrailConfig() }.getOrNull()
        val account = runCatching { tradingRepository.accountState.first() }.getOrNull()
        val journalEntries = runCatching { tradingRepository.journalEntries.first() }.getOrDefault(emptyList())
        val isGloballyLocked = if (guardrailCfg != null && account != null) {
            RiskGuardrailEvaluator.evaluate(
                config = guardrailCfg,
                accountState = account,
                journalEntries = journalEntries,
                isUsdBook = false
            ).isLocked
        } else false

        val liveInst = runCatching {
            findInstrument(marketDataRepository.instruments.first(), symbol)
        }.getOrNull()
        val seg = (liveInst?.let { BlastAssetRegistry.specForInstrument(it, nowIst.toLocalDate()) }
            ?: BlastAssetRegistry.specFor(symbol, nowIst.toLocalDate())).segment
        val segFeed = FeedHealthEvaluator.evaluateSegment(
            segment = seg,
            activeFeedType = marketDataRepository.activeFeedType.value,
            connectionStatus = marketDataRepository.liveConnectionStatus.value,
            segmentStatus = marketDataRepository.segmentStatuses.value[seg],
            riskControlsSuspended = marketDataRepository.riskControlsSuspended.value,
            maxStaleSeconds = autoCfg?.maxFeedStaleSeconds ?: 60
        )
        val pauseNewEntries = isGloballyLocked || (autoCfg?.pauseOnStaleFeed != false && segFeed.isStaleForAutoTrade)

        val result = if (!hasOpenForSymbol && pauseNewEntries) {
            val readiness = GammaBlastEngine.evaluateReadiness(
                input = input,
                now = nowIst,
                allow1DteMode = book.allow1DteMode,
                bypassWindowForSim = ignoreWindowFilter
            )
            val msg = if (isGloballyLocked) {
                "Global daily loss lock active — new Gamma Blast entries paused."
            } else {
                "Feed stale/offline — new Gamma Blast entries paused (${segFeed.label})."
            }
            GammaBlastSyncResult(
                trades = book.trades,
                event = null,
                readiness = readiness,
                skippedReason = msg
            )
        } else {
            withContext(Dispatchers.Default) {
                GammaBlastEngine.sync(
                    trades = book.trades,
                    input = input,
                    riskBudgetInr = book.riskBudgetInr,
                    now = nowIst,
                    allow1DteMode = book.allow1DteMode,
                    bypassWindowForSim = ignoreWindowFilter,
                    enforceDailyLimits = book.dailyLimitsEnabled,
                    enforceRiskBudget = book.riskBudgetEnabled,
                    maxTradesPerSymDay = book.maxTradesPerSymDay,
                    maxLossesPerSymDay = book.maxLossesPerSymDay
                )
            }
        }

        if (result.trades != book.trades) {
            gammaBlastBookStore.saveTrades(result.trades)
        }
        val ev = result.event
        if (ev != null && (book.alertsEnabled || fromBackground)) {
            runCatching {
                notificationManager.notifySetup(
                    title = "Blast · ${ev.symbol} (${ev.setup.code})",
                    body = ev.summary,
                    confidencePercent = result.readiness.dominantRegime?.score?.coerceIn(50, 99)
                        ?: result.readiness.totalScore.coerceIn(50, 99)
                )
            }
        }
        SyncOutcome(input = input, badge = badge, result = result)
    }

    suspend fun forceCloseTrade(tradeId: String): String? = syncMutex.withLock {
        val book = gammaBlastBookStore.bookFlow.first()
        val trade = book.trades.firstOrNull { it.tradeId == tradeId } ?: return@withLock null
        val (input, _) = buildMarketInput(trade.symbol)
        val (midPx, _) = GammaBlastEngine.priceOptionMid(
            symbol = trade.symbol,
            input = input,
            strike = trade.strike,
            optType = trade.optType,
            ist = ZonedDateTime.now(GammaBlastEngine.IST_ZONE)
        )
        val updated = GammaBlastEngine.forceClose(
            trades = book.trades,
            tradeId = tradeId,
            exitSpot = input.spot,
            exitMidPx = midPx
        )
        gammaBlastBookStore.saveTrades(updated)
        "Closed ${trade.symbol} ${trade.strike}${trade.optType} manually."
    }

    suspend fun buildMarketInput(symbol: String): Pair<GammaBlastMarketInput, String> =
        withContext(Dispatchers.IO) {
            val sym = symbol.trim().uppercase(Locale.US)
            val nowIst = ZonedDateTime.now(GammaBlastEngine.IST_ZONE)
            val nowMs = System.currentTimeMillis()
            val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
            val spotInst = findInstrument(instruments, sym)
            val spec = spotInst?.let { BlastAssetRegistry.specForInstrument(it, nowIst.toLocalDate()) }
                ?: BlastAssetRegistry.specFor(sym, nowIst.toLocalDate())
            val chain = if (spec.supportsOptionsChain) {
                runCatching {
                    marketDataRepository.fetchLiveOptionChain(sym, strikeWindow = 14)
                }.getOrNull()?.getOrNull()
            } else null

            val spot = chain?.spotPrice?.toDouble()?.takeIf { it > 0.0 }
                ?: spotInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
                ?: spec.defaultSpotFallback

            val vixInst = instruments.firstOrNull {
                val u = it.symbol.uppercase(Locale.US)
                u == "INDIAVIX" || u == "INDIA VIX" || u == "^INDIAVIX"
            }
            val vix = vixInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
                ?: chain?.atmIvPercent?.takeIf { it > 0.0 }
                ?: 14.0

            var bars = runCatching { signalRepository.getRecentCandles(sym, Timeframe.M5) }.getOrDefault(emptyList())
            if (bars.size < 12) {
                runCatching { signalRepository.loadHistory(sym, Timeframe.M5) }
                bars = runCatching { signalRepository.getRecentCandles(sym, Timeframe.M5) }.getOrDefault(emptyList())
            }

            // Approximate morning compression window using available intraday 5m bars (or fallback range)
            val morningBars = if (bars.size >= 6) bars.dropLast(1).takeLast(51) else bars
            val morningOpen = morningBars.firstOrNull()?.open?.takeIf { it > 0.0 } ?: spot
            val morningHigh = morningBars.maxOfOrNull { it.high }?.takeIf { it > 0.0 } ?: (spot * 1.0025)
            val morningLow = morningBars.minOfOrNull { it.low }?.takeIf { it > 0.0 } ?: (spot * 0.9975)
            val morningRangePct = ((morningHigh - morningLow) / max(1.0, morningOpen)).coerceAtLeast(0.0)

            val move15m = if (bars.size >= 4) bars.last().close - bars[bars.size - 4].close else 0.0
            val lastBar = bars.lastOrNull()
            val candleBodyRatio = if (lastBar != null && lastBar.high > lastBar.low) {
                (abs(lastBar.close - lastBar.open) / (lastBar.high - lastBar.low)).coerceIn(0.0, 1.0)
            } else 0.5
            val avgVol = if (bars.size >= 6) bars.dropLast(1).takeLast(10).map { it.volume.toDouble() }.average() else 0.0
            val volumeRatio = if (lastBar != null && avgVol > 0.0) {
                (lastBar.volume.toDouble() / avgVol).coerceIn(0.2, 5.0)
            } else 1.0

            // Compute 14-bar ATR on M5 candles for ATR-aware futures stops
            val atrWindow = bars.takeLast(15)
            val atr5m = if (atrWindow.size >= 2) {
                var trSum = 0.0
                for (i in 1 until atrWindow.size) {
                    val c = atrWindow[i]
                    val prevClose = atrWindow[i - 1].close
                    val tr = max(
                        c.high - c.low,
                        max(abs(c.high - prevClose), abs(c.low - prevClose))
                    )
                    trSum += tr.coerceAtLeast(0.0)
                }
                trSum / (atrWindow.size - 1)
            } else if (lastBar != null) {
                (lastBar.high - lastBar.low).coerceAtLeast(0.0)
            } else 0.0

            // Compute intraday VWAP approximation across available M5 session bars
            val vwapBars = bars.takeLast(75)
            var pvSum = 0.0
            var volSum = 0.0
            for (b in vwapBars) {
                val typical = (b.high + b.low + b.close) / 3.0
                val v = b.volume.toDouble().coerceAtLeast(0.0)
                pvSum += typical * v
                volSum += v
            }
            val aboveVwap: Boolean? = if (volSum > 0.0) spot >= (pvSum / volSum) else null

            val fallbackLot = spec.fallbackLotSize
            val exposure = chain?.let {
                ChainGreeksEngine.analyzeChain(
                    symbol = sym,
                    spot = spot,
                    chain = it,
                    lotSize = fallbackLot,
                    fallbackIvDecimal = vix / 100.0,
                    now = nowIst,
                    segment = spec.segment,
                    useBlack76 = spec.assetClass != BlastAssetClass.STOCKS
                )
            }

            val atmIvDecimal = exposure?.atmIvDecimal ?: (vix / 100.0)
            val totalCallOi = exposure?.totalCallOi ?: 0L
            val totalPutOi = exposure?.totalPutOi ?: 0L
            val putCallSkewPct = exposure?.putCallSkewPct ?: 0.0
            val skew25dPct = exposure?.skew25dPct ?: putCallSkewPct
            val butterfly25dPct = exposure?.butterfly25dPct ?: 0.0
            val otmCallOi = exposure?.otmCallOi ?: 0L

            // Record into 25-min rolling ring buffer and compute 15m deltas & z-scores across all 8 Blast regimes
            val diff = recordAndDiff(
                symbol = sym,
                nowMs = nowMs,
                atmIvDecimal = atmIvDecimal,
                vix = vix,
                putCallSkewPct = putCallSkewPct,
                skew25dPct = skew25dPct,
                butterfly25dPct = butterfly25dPct,
                callOi = totalCallOi,
                putOi = totalPutOi,
                otmCallOi = otmCallOi
            )
            // Fallback OTM call accumulation proxy from chain daily OI change when rolling buffer is still warming
            val chainOtmAccumPct = if (exposure != null && exposure.otmCallOi > 0L) {
                (exposure.otmCallOiChange.toDouble() / exposure.otmCallOi.toDouble()) * 100.0
            } else 0.0
            val effectiveOtmAccum = if (abs(diff.otmCallAccumPct) > 0.01) diff.otmCallAccumPct else chainOtmAccumPct

            val chainCallUnwindPct = if (exposure != null && exposure.totalCallOi > 0L && exposure.totalCallOiChange < 0L) {
                (abs(exposure.totalCallOiChange).toDouble() / exposure.totalCallOi.toDouble()) * 100.0
            } else 0.0
            val chainPutUnwindPct = if (exposure != null && exposure.totalPutOi > 0L && exposure.totalPutOiChange < 0L) {
                (abs(exposure.totalPutOiChange).toDouble() / exposure.totalPutOi.toDouble()) * 100.0
            } else 0.0
            val effectiveOiUnwindPct: Double? = if (exposure != null) {
                val maxChain = max(chainCallUnwindPct, chainPutUnwindPct)
                if (diff.oiUnwindPct > 0.01) diff.oiUnwindPct else maxChain
            } else null

            // Count consecutive trailing M5 closes strictly beyond the OI call/put wall
            val consecutiveWallCloses: Int? = if (exposure != null && bars.size >= 2 &&
                (exposure.maxCallOiStrike > 0.0 || exposure.maxPutOiStrike > 0.0)
            ) {
                val callWall = exposure.maxCallOiStrike
                val putWall = exposure.maxPutOiStrike
                var callBreaks = 0
                var putBreaks = 0
                for (i in bars.indices.reversed()) {
                    if (callWall > 0.0 && bars[i].close > callWall) callBreaks++ else break
                }
                for (i in bars.indices.reversed()) {
                    if (putWall > 0.0 && bars[i].close < putWall) putBreaks++ else break
                }
                max(callBreaks, putBreaks)
            } else null

            val oiFlow = if (exposure != null) {
                val denom = abs(exposure.totalPutOiChange) + abs(exposure.totalCallOiChange)
                if (denom > 0L) {
                    ((exposure.totalPutOiChange - exposure.totalCallOiChange).toDouble() / denom.toDouble())
                        .coerceIn(-1.0, 1.0)
                } else 0.0
            } else 0.0

            val atmEntry = exposure?.strikes?.minByOrNull { abs(it.strike - spot) }
            val atmStrikeOi = atmEntry?.combinedOi ?: 0L
            val estPrem = (exposure?.atmStraddleInr?.div(2.0) ?: (spot * 0.001)).coerceAtLeast(1.0)
            // Conservative synthetic spread proxy when broker snapshot lacks L2 bid/ask depth
            val estSpreadPct = when {
                estPrem >= 40.0 -> 1.6
                estPrem >= 15.0 -> 2.4
                else -> 3.6
            }

            val dteTrading = exposure?.tradingDaysToExpiry
                ?: if (spec.assetClass == BlastAssetClass.INDICES) {
                    IndexContractRegistry.tradingDaysToExpiry(sym, nowIst.toLocalDate())
                } else 5

            val executionRoute = HybridExecutionRouter.route(
                spec = spec,
                spot = spot,
                direction = if (move15m >= 0.0) 1 else -1,
                setup = null,
                hasLiveOptionChain = chain != null,
                estimatedSpreadPct = estSpreadPct,
                atmStrikeOi = atmStrikeOi
            )

            val badge = when {
                exposure != null && bars.size >= 6 -> "${spec.assetClass.shortLabel} • GEX+M5"
                exposure != null -> "${spec.assetClass.shortLabel} • LIVE GEX"
                !spec.supportsOptionsChain && bars.size >= 6 -> "${spec.assetClass.shortLabel} • FUT+M5"
                bars.size >= 6 -> "${spec.assetClass.shortLabel} • SPOT+M5"
                else -> "${spec.assetClass.shortLabel} • FALLBACK"
            }

            GammaBlastMarketInput(
                symbol = sym,
                spot = spot,
                vix = vix,
                morningOpen = morningOpen,
                morningHigh = morningHigh,
                morningLow = morningLow,
                morningRangePct = morningRangePct,
                move15m = move15m,
                candleBodyRatio = candleBodyRatio,
                volumeRatio = volumeRatio,
                atmIvDecimal = atmIvDecimal,
                ivChange15mPct = diff.ivChange15mPct,
                vixChange15mPct = diff.vixChange15mPct,
                volOfVolPct = diff.volOfVolPct,
                putCallSkewPct = putCallSkewPct,
                skewChange15mPct = diff.skewChange15mPct,
                otmCallAccumPct = effectiveOtmAccum,
                estimatedSpreadPct = estSpreadPct,
                estimatedAtmPremium = estPrem,
                atmStrikeOi = atmStrikeOi,
                oiFlow = oiFlow,
                callOiUnwind = diff.callUnwind || (exposure?.totalCallOiChange ?: 0L) < 0L,
                putOiUnwind = diff.putUnwind || (exposure?.totalPutOiChange ?: 0L) < 0L,
                tradingDaysToExpiry = dteTrading,
                lotSize = fallbackLot,
                exposure = exposure,
                assetClass = spec.assetClass,
                currencySymbol = spec.currencySymbol,
                hasLiveOptionChain = chain != null,
                executionRoute = executionRoute,
                butterflyChangePct = diff.butterflyChangePct,
                butterflyZScore = diff.butterflyZScore,
                skewZScore = diff.skewZScore,
                skewZeroCross = diff.skewZeroCross,
                atr5m = atr5m,
                aboveVwap = aboveVwap,
                consecutiveWallCloses = consecutiveWallCloses,
                oiUnwindPct = effectiveOiUnwindPct
            ) to badge
        }

    private fun recordAndDiff(
        symbol: String,
        nowMs: Long,
        atmIvDecimal: Double,
        vix: Double,
        putCallSkewPct: Double,
        skew25dPct: Double,
        butterfly25dPct: Double,
        callOi: Long,
        putOi: Long,
        otmCallOi: Long
    ): RollingDiff = synchronized(rollingHistory) {
        val buf = rollingHistory.getOrPut(symbol) { ArrayDeque() }
        while (buf.isNotEmpty() && nowMs - buf.first.timestampMs > 25L * 60_000L) {
            buf.removeFirst()
        }
        buf.addLast(
            SnapshotPoint(
                timestampMs = nowMs,
                atmIvDecimal = atmIvDecimal,
                vix = vix,
                putCallSkewPct = putCallSkewPct,
                skew25dPct = skew25dPct,
                butterfly25dPct = butterfly25dPct,
                callOi = callOi,
                putOi = putOi,
                otmCallOi = otmCallOi
            )
        )

        val emptyDiff = RollingDiff(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false, 0.0, false, false, 0.0)
        val targetAgo = nowMs - 15L * 60_000L
        val ref = buf.minByOrNull { abs(it.timestampMs - targetAgo) } ?: return emptyDiff
        if (nowMs - ref.timestampMs < 60_000L) {
            return emptyDiff
        }
        val ivChgPct = if (ref.atmIvDecimal > 0.0) ((atmIvDecimal - ref.atmIvDecimal) / ref.atmIvDecimal) * 100.0 else 0.0
        val vixChgPct = if (ref.vix > 0.0) ((vix - ref.vix) / ref.vix) * 100.0 else 0.0
        val skewChgPct = skew25dPct - ref.skew25dPct
        val butterflyChgPct = if (abs(ref.butterfly25dPct) > 0.1) {
            ((butterfly25dPct - ref.butterfly25dPct) / abs(ref.butterfly25dPct)) * 100.0
        } else 0.0
        val skewZeroCross = (ref.skew25dPct < 0.0 && skew25dPct > 0.0) || (ref.skew25dPct > 0.0 && skew25dPct < 0.0)
        val otmCallAccumPct = if (ref.otmCallOi > 0L) ((otmCallOi - ref.otmCallOi).toDouble() / ref.otmCallOi.toDouble()) * 100.0 else 0.0

        // Estimate vol-of-vol as range of ATM IV % across rolling samples
        var minIv = atmIvDecimal
        var maxIv = atmIvDecimal
        var skewSum = 0.0
        var bfSum = 0.0
        for (p in buf) {
            if (p.atmIvDecimal < minIv) minIv = p.atmIvDecimal
            if (p.atmIvDecimal > maxIv) maxIv = p.atmIvDecimal
            skewSum += p.skew25dPct
            bfSum += p.butterfly25dPct
        }
        val volOfVolPct = if (minIv > 0.0) ((maxIv - minIv) / minIv) * 100.0 else 0.0

        var skewZ = 0.0
        var bfZ = 0.0
        if (buf.size >= 4) {
            val n = buf.size.toDouble()
            val skewMean = skewSum / n
            val bfMean = bfSum / n
            var skewVar = 0.0
            var bfVar = 0.0
            for (p in buf) {
                val ds = p.skew25dPct - skewMean
                val db = p.butterfly25dPct - bfMean
                skewVar += ds * ds
                bfVar += db * db
            }
            val skewStd = kotlin.math.sqrt(skewVar / n)
            val bfStd = kotlin.math.sqrt(bfVar / n)
            if (skewStd > 1e-4) skewZ = (skew25dPct - skewMean) / skewStd
            if (bfStd > 1e-4) bfZ = (butterfly25dPct - bfMean) / bfStd
        }

        val callUnwind = ref.callOi > 0L && callOi < ref.callOi
        val putUnwind = ref.putOi > 0L && putOi < ref.putOi
        val callUnwindPct = if (callUnwind) ((ref.callOi - callOi).toDouble() / ref.callOi.toDouble()) * 100.0 else 0.0
        val putUnwindPct = if (putUnwind) ((ref.putOi - putOi).toDouble() / ref.putOi.toDouble()) * 100.0 else 0.0
        val oiUnwindPct = max(callUnwindPct, putUnwindPct)

        return RollingDiff(
            ivChange15mPct = ivChgPct,
            vixChange15mPct = vixChgPct,
            volOfVolPct = volOfVolPct,
            skewChange15mPct = skewChgPct,
            butterflyChangePct = butterflyChgPct,
            butterflyZScore = bfZ,
            skewZScore = skewZ,
            skewZeroCross = skewZeroCross,
            otmCallAccumPct = otmCallAccumPct,
            callUnwind = callUnwind,
            putUnwind = putUnwind,
            oiUnwindPct = oiUnwindPct
        )
    }

    private fun findInstrument(instruments: List<Instrument>, sym: String): Instrument? {
        return instruments.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
            ?: instruments.firstOrNull {
                val u = it.symbol.uppercase(Locale.US)
                (sym == "NIFTY" && (u.contains("NIFTY 50") || u == "NIFTY50")) ||
                    (sym == "SENSEX" && u.contains("SENSEX"))
            }
    }

    suspend fun evaluateReadinessOnly(
        input: GammaBlastMarketInput,
        allow1DteMode: Boolean,
        bypassWindowForSim: Boolean
    ): GammaBlastReadiness = withContext(Dispatchers.Default) {
        GammaBlastEngine.evaluateReadiness(
            input = input,
            now = ZonedDateTime.now(GammaBlastEngine.IST_ZONE),
            allow1DteMode = allow1DteMode,
            bypassWindowForSim = bypassWindowForSim
        )
    }

    companion object {
        private const val MAX_BACKGROUND_SCAN_SYMBOLS = 10
    }
}
