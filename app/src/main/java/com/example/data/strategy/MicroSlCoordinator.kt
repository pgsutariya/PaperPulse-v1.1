package com.example.data.strategy

import com.example.data.notifications.TradeNotificationManager
import com.example.data.preferences.MicroSlBookStore
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.options.IndexLotSize
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.FeedHealthEvaluator
import com.example.domain.strategy.MicroSlEngine
import com.example.domain.strategy.MicroSlMarketInput
import com.example.domain.strategy.MicroSlSyncResult
import com.example.domain.strategy.MicroSlTradeStatus
import com.example.domain.strategy.RiskGuardrailEvaluator
import com.example.domain.strategy.TrailingAtrCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Shared singleton coordinator for Dynamic Micro SL live evaluation, background auto-sync,
 * daily loss-lock enforcement (via [MicroSlEngine]), and push notifications.
 * Used by both [com.example.data.scan.ScheduledScanRunner] and
 * [com.example.ui.screens.strategy.MicroSlViewModel].
 */
@Singleton
class MicroSlCoordinator @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val signalRepository: SignalRepository,
    private val microSlBookStore: MicroSlBookStore,
    private val prefsRepository: TradingPreferencesRepository,
    private val notificationManager: TradeNotificationManager
) {
    private val syncMutex = Mutex()
    private var lastBackgroundSyncMs: Long = 0L

    private val indexHeavyweightWeights: Map<String, Map<String, Double>> = mapOf(
        "NIFTY" to mapOf(
            "HDFCBANK" to 0.115,
            "RELIANCE" to 0.090,
            "ICICIBANK" to 0.082,
            "INFY" to 0.060,
            "TCS" to 0.040
        ),
        "SENSEX" to mapOf(
            "HDFCBANK" to 0.145,
            "RELIANCE" to 0.115,
            "ICICIBANK" to 0.105,
            "INFY" to 0.075,
            "TCS" to 0.050
        ),
        "BANKNIFTY" to mapOf(
            "HDFCBANK" to 0.290,
            "ICICIBANK" to 0.230,
            "SBIN" to 0.100,
            "KOTAKBANK" to 0.090,
            "AXISBANK" to 0.090
        ),
        "FINNIFTY" to mapOf(
            "HDFCBANK" to 0.300,
            "ICICIBANK" to 0.200,
            "SBIN" to 0.080,
            "KOTAKBANK" to 0.080,
            "BAJFINANCE" to 0.070
        ),
        "BANKEX" to mapOf(
            "HDFCBANK" to 0.280,
            "ICICIBANK" to 0.220,
            "SBIN" to 0.100,
            "KOTAKBANK" to 0.090,
            "AXISBANK" to 0.090
        )
    )

    data class SyncOutcome(
        val input: MicroSlMarketInput,
        val badge: String,
        val result: MicroSlSyncResult
    )

    /**
     * Background tick called from [com.example.data.scan.ScheduledScanRunner.startLiveBridge].
     * Throttled to once every [cooldownMs] so it never saturates broker APIs or CPU.
     */
    suspend fun syncBackgroundIfEnabled(
        nowMillis: Long = System.currentTimeMillis(),
        cooldownMs: Long = 60_000L
    ): Int {
        if (nowMillis - lastBackgroundSyncMs < cooldownMs) return 0
        val book = runCatching { microSlBookStore.bookFlow.first() }.getOrNull() ?: return 0
        val hasOpen = book.trades.any { it.status == MicroSlTradeStatus.OPEN }
        val autoCfg = runCatching { prefsRepository.getAutoPaperTradeConfig() }.getOrNull()
        val shouldEnterNew = book.autoSyncEnabled || (autoCfg?.isTabEnabled("MICRO_SL") == true)
        if (!shouldEnterNew && !hasOpen) return 0

        val nowIst = ZonedDateTime.now(MicroSlEngine.IST_ZONE)
        val hhmm = nowIst.hour * 100 + nowIst.minute
        if (!hasOpen && (hhmm < 945 || hhmm > 1445)) return 0
        if (hhmm > 1530 && !hasOpen) return 0

        lastBackgroundSyncMs = nowMillis
        var events = 0
        for (sym in BACKGROUND_SYMBOLS) {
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
        val book = microSlBookStore.bookFlow.first()
        val hasOpenForSymbol = book.trades.any {
            it.status == MicroSlTradeStatus.OPEN && it.symbol.equals(symbol, ignoreCase = true)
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
        val spec = MicroSlEngine.marketSpecFor(symbol, input.spot, input.segment, input.tickSize)
        val segFeed = FeedHealthEvaluator.evaluateSegment(
            segment = spec.segment,
            activeFeedType = marketDataRepository.activeFeedType.value,
            connectionStatus = marketDataRepository.liveConnectionStatus.value,
            segmentStatus = marketDataRepository.segmentStatuses.value[spec.segment],
            riskControlsSuspended = marketDataRepository.riskControlsSuspended.value,
            maxStaleSeconds = autoCfg?.maxFeedStaleSeconds ?: 60
        )
        val pauseNewEntries = isGloballyLocked || (autoCfg?.pauseOnStaleFeed != false && segFeed.isStaleForAutoTrade)
        val result = if (!hasOpenForSymbol && pauseNewEntries) {
            val statusMsg = if (isGloballyLocked) {
                "Global daily loss lock active — new Micro SL entries paused."
            } else {
                "Feed stale/offline — new Micro SL entries paused (${segFeed.label})."
            }
            MicroSlSyncResult(trades = book.trades, event = null, skippedReason = statusMsg)
        } else {
            withContext(Dispatchers.Default) {
                MicroSlEngine.sync(
                    trades = book.trades,
                    input = input,
                    now = ZonedDateTime.now(MicroSlEngine.IST_ZONE),
                    ignoreWindowFilter = ignoreWindowFilter
                )
            }
        }
        if (result.trades != book.trades) {
            microSlBookStore.saveTrades(result.trades)
        }
        val ev = result.event
        if (ev != null && (book.alertsEnabled || fromBackground)) {
            runCatching {
                notificationManager.notifySetup(
                    title = "Micro SL · ${ev.symbol}",
                    body = ev.summary,
                    confidencePercent = 80
                )
            }
        }
        SyncOutcome(input = input, badge = badge, result = result)
    }

    suspend fun forceCloseTrade(tradeId: String): String? = syncMutex.withLock {
        val book = microSlBookStore.bookFlow.first()
        val trade = book.trades.firstOrNull { it.tradeId == tradeId } ?: return@withLock null
        val (input, _) = buildMarketInput(trade.symbol)
        val exitOptPx = MicroSlEngine.priceOption(
            symbol = trade.symbol,
            spot = input.spot,
            strike = trade.strike,
            optType = trade.optType,
            dte = input.dte,
            ivDecimal = input.ivDecimal,
            skewLocked = trade.skewLocked,
            chain = input.chain
        ).first
        val updated = MicroSlEngine.forceClose(
            trades = book.trades,
            tradeId = tradeId,
            exitSpot = input.spot,
            exitOptPx = exitOptPx
        )
        microSlBookStore.saveTrades(updated)
        "Closed ${trade.symbol} ${trade.strike}${trade.optType} manually."
    }

    suspend fun buildMarketInput(symbol: String): Pair<MicroSlMarketInput, String> =
        withContext(Dispatchers.IO) {
            val sym = symbol.trim().uppercase(Locale.US)
            val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
            val chainResult = runCatching {
                marketDataRepository.fetchLiveOptionChain(sym, strikeWindow = 12)
            }.getOrNull()
            val chain = chainResult?.getOrNull()

            val spotInst = findInstrumentForSymbol(instruments, sym)
            val isCrypto = MicroSlEngine.isCryptoSymbol(sym) || spotInst?.segment == MarketSegment.CRYPTO
            val spot = chain?.spotPrice?.toDouble()?.takeIf { it > 0.0 }
                ?: spotInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
                ?: if (isCrypto) 0.0 else if (sym == "SENSEX") 80_000.0 else 24_500.0

            val vixInst = instruments.firstOrNull {
                val u = it.symbol.uppercase(Locale.US)
                u == "INDIAVIX" || u == "INDIA VIX" || u == "^INDIAVIX"
            }
            val vix = vixInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
                ?: chain?.atmIvPercent?.takeIf { it > 0.0 }
                ?: 14.0
            val sigmaDay = spot * (vix / 100.0) / sqrt(252.0)

            var bars = runCatching {
                signalRepository.getRecentCandles(sym, Timeframe.M5)
            }.getOrDefault(emptyList())
            if (bars.size < 15) {
                runCatching { signalRepository.loadHistory(sym, Timeframe.M5) }
                bars = runCatching {
                    signalRepository.getRecentCandles(sym, Timeframe.M5)
                }.getOrDefault(emptyList())
            }

            val atr5m = if (bars.size >= 15) {
                TrailingAtrCalculator.computeWilderAtr(bars, 14)
            } else null
            val move15m = if (bars.size >= 4) {
                bars.last().close - bars[bars.size - 4].close
            } else 0.0
            val recent2 = bars.takeLast(2)
            val barHigh = recent2.maxOfOrNull { it.high } ?: spot
            val barLow = recent2.minOfOrNull { it.low } ?: spot

            val rvAnnual = if (bars.size >= 12) {
                val returns = bars.takeLast(25).zipWithNext { a, b ->
                    if (a.close > 0.0 && b.close > 0.0) ln(b.close / a.close) else 0.0
                }
                val mean = returns.average()
                val variance = returns.sumOf { (it - mean) * (it - mean) } / max(1, returns.size - 1)
                sqrt(variance) * sqrt(75.0 * 252.0)
            } else {
                vix / 100.0
            }.coerceAtLeast(0.05)

            val ivDecimal = ((chain?.atmIvPercent ?: vix) / 100.0).coerceIn(0.05, 1.50)
            val ivRvRatio = ivDecimal / rvAnnual
            val ivRvVerdict = when {
                ivRvRatio < 0.95 -> "CHEAP"
                ivRvRatio > 1.15 -> "RICH"
                else -> "FAIR"
            }

            val support = extractSupportWall(chain, spot)
            val resistance = extractResistanceWall(chain, spot)
            val maxPain = chain?.maxPainStrike?.toDouble() ?: 0.0
            val pcr = chain?.pcr ?: 1.0
            val dte = chain?.expiry?.let {
                OptionGreeksCalculator.parseExpiryToYears(it) * 365.0
            } ?: 1.0
            val oiFlow = computeOiFlow(chain)
            val buildupVote = computeAtmBuildupVote(chain, spot)

            val nseEquities = instruments.filter { it.segment == MarketSegment.NSE }
            val advances = nseEquities.count { it.changePercent.toDouble() > 0.0 }
            val declines = nseEquities.count { it.changePercent.toDouble() < 0.0 }
            val breadth = if (advances + declines > 0) {
                (advances - declines).toDouble() / (advances + declines).toDouble()
            } else 0.0

            val (hmOk, hmModelMove) = if (sym in MicroSlEngine.HEATMAP_INDICES) {
                computeHeavyweightModel(sym, instruments, spot)
            } else {
                false to 0.0
            }

            val volUnitForScore = atr5m ?: (MicroSlEngine.VOL_UNIT_SIGMA_FALLBACK * sigmaDay)
            val momNorm = if (volUnitForScore > 0.0) (move15m / (2.0 * volUnitForScore)).coerceIn(-1.0, 1.0) else 0.0
            val pcrBias = ((pcr - 1.0) / 0.4).coerceIn(-1.0, 1.0)
            val compositeScore = ((oiFlow * 35.0) + (breadth * 30.0) + (momNorm * 20.0) + (pcrBias * 15.0))
                .coerceIn(-100.0, 100.0)

            val spec = MicroSlEngine.marketSpecFor(sym, spot, spotInst?.segment, spotInst?.tickSize?.toDouble())
            val resolvedLot = spotInst?.lotSize?.takeIf { it > 0 }
                ?: IndexLotSize.forSymbolOrDefault(sym, spec.defaultLotMultiplier)
            val resolvedTick = spotInst?.tickSize?.toDouble()?.takeIf { it > 0.0 } ?: spec.tickSize

            val badge = when {
                isCrypto && spot <= 0.0 -> "NO LIVE CRYPTO FEED"
                !spec.isSupported -> "NO FEED"
                isCrypto && atr5m != null -> "SHADOW · CRYPTO + ATR5 (BINANCE/BYBIT)"
                isCrypto -> "SHADOW · CRYPTO (BINANCE/BYBIT)"
                spec.isShadow && chain != null && atr5m != null -> "SHADOW · ${spec.marketLabel} + ATR5"
                spec.isShadow && atr5m != null -> "SHADOW · ${spec.marketLabel} + ATR5"
                spec.isShadow -> "SHADOW · ${spec.marketLabel}"
                chain != null && atr5m != null -> "LIVE CHAIN + ATR5"
                chain != null -> "LIVE CHAIN + σ"
                atr5m != null -> "SPOT + ATR5"
                else -> "SIM / FALLBACK"
            }

            MicroSlMarketInput(
                symbol = sym,
                spot = spot,
                vix = vix,
                atr5m = atr5m,
                sigmaDay = sigmaDay,
                barHigh = barHigh,
                barLow = barLow,
                support = support,
                resistance = resistance,
                maxPain = maxPain,
                pcr = pcr,
                dte = dte,
                ivDecimal = ivDecimal,
                ivRvRatio = ivRvRatio,
                ivRvVerdict = ivRvVerdict,
                score = compositeScore,
                weightedBreadth = breadth,
                oiFlow = oiFlow,
                buildupVote = buildupVote,
                move15m = move15m,
                heatmapOk = hmOk,
                heatmapModelMove = hmModelMove,
                lotSize = resolvedLot,
                chain = chain,
                segment = spotInst?.segment ?: spec.segment,
                tickSize = resolvedTick
            ) to badge
        }

    private fun findInstrumentForSymbol(instruments: List<Instrument>, sym: String): Instrument? {
        return instruments.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
            ?: instruments.firstOrNull {
                val u = it.symbol.uppercase(Locale.US)
                (sym == "NIFTY" && (u.contains("NIFTY 50") || u == "NIFTY50")) ||
                    (sym == "SENSEX" && u.contains("SENSEX"))
            }
    }

    private fun extractResistanceWall(chain: OptionChainSnapshot?, spot: Double): Double {
        if (chain == null || chain.rows.isEmpty()) return 0.0
        val above = chain.rows.filter { it.strikePrice.toDouble() >= spot }
        return above.ifEmpty { chain.rows }.maxByOrNull { it.call?.openInterest ?: 0L }?.strikePrice?.toDouble() ?: 0.0
    }

    private fun extractSupportWall(chain: OptionChainSnapshot?, spot: Double): Double {
        if (chain == null || chain.rows.isEmpty()) return 0.0
        val below = chain.rows.filter { it.strikePrice.toDouble() <= spot }
        return below.ifEmpty { chain.rows }.maxByOrNull { it.put?.openInterest ?: 0L }?.strikePrice?.toDouble() ?: 0.0
    }

    private fun computeOiFlow(chain: OptionChainSnapshot?): Double {
        if (chain == null || chain.rows.isEmpty()) return 0.0
        var putChg = 0L
        var callChg = 0L
        chain.rows.forEach { row ->
            putChg += row.put?.oiChange ?: 0L
            callChg += row.call?.oiChange ?: 0L
        }
        val denom = abs(putChg) + abs(callChg)
        return if (denom > 0L) ((putChg - callChg).toDouble() / denom.toDouble()).coerceIn(-1.0, 1.0) else 0.0
    }

    private fun computeAtmBuildupVote(chain: OptionChainSnapshot?, spot: Double): Double {
        if (chain == null || chain.rows.isEmpty()) return 0.0
        val sorted = chain.rows.sortedBy { abs(it.strikePrice.toDouble() - spot) }.take(7)
        val putChg = sorted.sumOf { it.put?.oiChange ?: 0L }
        val callChg = sorted.sumOf { it.call?.oiChange ?: 0L }
        return when {
            putChg > callChg -> 1.0
            callChg > putChg -> -1.0
            else -> 0.0
        }
    }

    private fun computeHeavyweightModel(
        indexSymbol: String,
        instruments: List<Instrument>,
        indexSpot: Double
    ): Pair<Boolean, Double> {
        val weights = indexHeavyweightWeights[indexSymbol.uppercase(Locale.US)] ?: return false to 0.0
        var found = 0
        var weightedPctSum = 0.0
        var weightSum = 0.0
        weights.forEach { (sym, w) ->
            val inst = instruments.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
            if (inst != null && inst.ltp.toDouble() > 0.0) {
                weightedPctSum += (inst.changePercent.toDouble() / 100.0) * w
                weightSum += w
                found++
            }
        }
        if (found < 3 || weightSum <= 0.0) return false to 0.0
        val impliedMovePts = (weightedPctSum / weightSum) * indexSpot * 0.25
        return true to impliedMovePts
    }

    companion object {
        private val BACKGROUND_SYMBOLS = listOf("NIFTY", "SENSEX")
    }
}
