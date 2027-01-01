package com.example.domain.strategy

import com.example.domain.engine.MarketClock
import com.example.domain.model.AccountState
import com.example.domain.model.TradeJournalEntry
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import kotlin.math.ceil

@Serializable
data class RiskGuardrailConfig(
    val enabled: Boolean = true,
    val maxDailyLossPercent: Double = 3.0,
    val maxConsecutiveLosses: Int = 3,
    val cooldownMinutes: Int = 30,
    val maxTradesPerDay: Int = 10,
    val riskPerTradePercent: Double = 1.0,
    val overrideUntilMillis: Long? = null
) {
    fun sanitized(): RiskGuardrailConfig = copy(
        maxDailyLossPercent = maxDailyLossPercent.coerceIn(0.5, 25.0),
        maxConsecutiveLosses = maxConsecutiveLosses.coerceIn(1, 10),
        cooldownMinutes = cooldownMinutes.coerceIn(0, 240),
        maxTradesPerDay = maxTradesPerDay.coerceIn(1, 100),
        riskPerTradePercent = riskPerTradePercent.coerceIn(0.25, 10.0)
    )

    companion object {
        val DEFAULT = RiskGuardrailConfig()
    }
}

@Serializable
enum class AutoTradeSessionWindow(val label: String, val description: String) {
    ALL("All Hours", "Trade throughout full session"),
    OPENING_DRIVE("Opening (09:20–11:30)", "Morning momentum window IST"),
    POWER_HOUR("Closing (13:30–15:15)", "Afternoon institutional push IST")
}

@Serializable
data class AutoPaperTradeConfig(
    val enabled: Boolean = false,
    val minConfidenceScore: Int = 72,
    val requireMtfConfluence: Boolean = true,
    val maxConcurrentAutoTrades: Int = 2,
    val riskPerTradePercent: Double = 1.0,
    val allowedPatterns: Set<String> = DEFAULT_PATTERNS,
    val enabledTabKeys: Set<String> = DEFAULT_TAB_KEYS,
    val targetBookId: String = com.example.domain.model.PaperBook.SCALPING.id,
    val maxAutoTradesPerDay: Int = 5,
    val perSymbolCooldownMinutes: Int = 20,
    val sessionWindow: AutoTradeSessionWindow = AutoTradeSessionWindow.ALL,
    val dryRunOnly: Boolean = false,
    val pauseOnStaleFeed: Boolean = true,
    val maxFeedStaleSeconds: Int = 60
) {
    fun isTabEnabled(tabKey: String): Boolean =
        enabled && enabledTabKeys.any {
            it.equals(tabKey, ignoreCase = true) ||
                (tabKey.equals("PATTERN_OTE", ignoreCase = true) && it.equals("SETUPS", ignoreCase = true))
        }

    fun sanitized(): AutoPaperTradeConfig = copy(
        minConfidenceScore = minConfidenceScore.coerceIn(50, 95),
        maxConcurrentAutoTrades = maxConcurrentAutoTrades.coerceIn(1, 10),
        riskPerTradePercent = riskPerTradePercent.coerceIn(0.25, 5.0),
        allowedPatterns = allowedPatterns.ifEmpty { DEFAULT_PATTERNS },
        enabledTabKeys = enabledTabKeys.ifEmpty { DEFAULT_TAB_KEYS },
        targetBookId = com.example.domain.model.PaperBook.fromId(targetBookId).id,
        maxAutoTradesPerDay = maxAutoTradesPerDay.coerceIn(1, 25),
        perSymbolCooldownMinutes = perSymbolCooldownMinutes.coerceIn(0, 180),
        maxFeedStaleSeconds = maxFeedStaleSeconds.coerceIn(15, 300)
    )

    companion object {
        val DEFAULT_PATTERNS = setOf(
            "OTE_FIB_ENGULFING",
            "VWAP_EMA9_21_RSI5_SCALP",
            "EMA11_PIVOT_SCALP",
            "LIQUIDITY_DELTA_HTF",
            "WHALE_PIVOT",
            "DELTA_FLIP",
            "BULLISH_ENGULFING",
            "BEARISH_ENGULFING",
            "KL_STRATEGY",
            "CZC"
        )
        val DEFAULT_TAB_KEYS = setOf(
            "ACTIVE",
            "MICRO_SL",
            "GAMMA_BLAST",
            "AMD_POC",
            "QUANT_GROWTHVISTA",
            "PATTERN_OTE",
            "FNO_DATA_DASH",
            "LIQ_DELTA_HTF",
            "WHALE_FOOTPRINT",
            "OPTION_SCALPER",
            "SCANNER",
            "MMC"
        )
        val DEFAULT = AutoPaperTradeConfig()
    }
}

data class RiskGuardrailStatus(
    val config: RiskGuardrailConfig = RiskGuardrailConfig.DEFAULT,
    val isLocked: Boolean = false,
    val reasons: List<String> = emptyList(),
    val cooldownRemainingMinutes: Int = 0,
    val todayRealizedPnlInr: BigDecimal = BigDecimal.ZERO,
    val todayRealizedPnlUsd: BigDecimal = BigDecimal.ZERO,
    val todayLossUsedPercent: Double = 0.0,
    val consecutiveLossesToday: Int = 0,
    val tradesCountToday: Int = 0,
    val manualOverrideActive: Boolean = false
) {
    val primaryReason: String? get() = reasons.firstOrNull()
}

object RiskGuardrailEvaluator {

    fun evaluate(
        config: RiskGuardrailConfig,
        accountState: AccountState,
        journalEntries: List<TradeJournalEntry>,
        isUsdBook: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): RiskGuardrailStatus {
        val cleanConfig = config.sanitized()
        val todayIst = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).toLocalDate()
        val todayAll = journalEntries.filter { entry ->
            Instant.ofEpochMilli(entry.closedAtMillis).atZone(MarketClock.IST_ZONE).toLocalDate() == todayIst
        }
        val todayInrPnl = todayAll
            .filter { !it.segment.isUsdDenominated }
            .fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) }
        val todayUsdPnl = todayAll
            .filter { it.segment.isUsdDenominated }
            .fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) }

        val bookTrades = todayAll
            .filter { it.segment.isUsdDenominated == isUsdBook }
            .sortedBy { it.closedAtMillis }

        val bookPnl = if (isUsdBook) todayUsdPnl else todayInrPnl
        val capital = if (isUsdBook) {
            accountState.cryptoVirtualCapital.toDouble().takeIf { it > 0.0 } ?: 10_000.0
        } else {
            accountState.virtualCapital.toDouble().takeIf { it > 0.0 } ?: 1_000_000.0
        }

        val lossUsedPercent = if (bookPnl < BigDecimal.ZERO) {
            ((-bookPnl.toDouble()) / capital) * 100.0
        } else {
            0.0
        }

        var consecutiveLosses = 0
        for (i in bookTrades.indices.reversed()) {
            val trade = bookTrades[i]
            if (trade.netPnl < BigDecimal.ZERO) {
                consecutiveLosses++
            } else if (trade.netPnl > BigDecimal.ZERO) {
                break
            } else {
                break
            }
        }

        val cooldownRemaining = if (
            consecutiveLosses >= cleanConfig.maxConsecutiveLosses &&
            cleanConfig.cooldownMinutes > 0 &&
            bookTrades.isNotEmpty()
        ) {
            val lastLossMillis = bookTrades.last().closedAtMillis
            val cooldownEnd = lastLossMillis + cleanConfig.cooldownMinutes * 60_000L
            if (nowMillis < cooldownEnd) {
                ceil((cooldownEnd - nowMillis) / 60_000.0).toInt().coerceAtLeast(1)
            } else {
                0
            }
        } else {
            0
        }

        val reasons = buildList {
            if (lossUsedPercent >= cleanConfig.maxDailyLossPercent) {
                add(
                    String.format(
                        Locale.US,
                        "Daily max-loss limit hit (-%.2f%% vs -%.1f%% limit)",
                        lossUsedPercent,
                        cleanConfig.maxDailyLossPercent
                    )
                )
            }
            if (bookTrades.size >= cleanConfig.maxTradesPerDay) {
                add("Daily max trades cap reached (${bookTrades.size}/${cleanConfig.maxTradesPerDay})")
            }
            if (cooldownRemaining > 0) {
                add("Loss-streak cooldown (${consecutiveLosses} losses • ${cooldownRemaining}m left)")
            }
        }

        val overrideActive = cleanConfig.overrideUntilMillis != null && nowMillis < cleanConfig.overrideUntilMillis
        val isLocked = cleanConfig.enabled && reasons.isNotEmpty() && !overrideActive

        return RiskGuardrailStatus(
            config = cleanConfig,
            isLocked = isLocked,
            reasons = reasons,
            cooldownRemainingMinutes = cooldownRemaining,
            todayRealizedPnlInr = todayInrPnl,
            todayRealizedPnlUsd = todayUsdPnl,
            todayLossUsedPercent = lossUsedPercent,
            consecutiveLossesToday = consecutiveLosses,
            tradesCountToday = bookTrades.size,
            manualOverrideActive = overrideActive
        )
    }
}
