package com.example.domain.notifications

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Every user-controllable notification type across PaperPulse. */
enum class NotificationCategory(
    val title: String,
    val description: String
) {
    TRADE_ACTIVITY(
        title = "Order & Trade Activity",
        description = "Order fills, pending order updates, averaging, and fund transfers"
    ),
    SL_TARGET_EXITS(
        title = "SL, TSL & Target Exits",
        description = "Position stop-loss, trailing SL, target exits, and intraday square-offs"
    ),
    NEW_SIGNALS(
        title = "New Trade Signals",
        description = "New strategy signals, Quant & Growthvista alerts, and BTST/STBT setups"
    ),
    SIGNAL_OUTCOMES(
        title = "Signal Outcomes (T1 / T2 / SL)",
        description = "Live Target 1, Target 2, and Stop-Loss resolution updates for active signals"
    ),
    SETUPS(
        title = "Setup Notifications",
        description = "Pattern & tracked setup lifecycle alerts (Armed, Triggered, Targets, Stop-to-Cost)"
    ),
    DATA_DASH(
        title = "Data Dash Notifications",
        description = "Option-chain & F&O tier alerts (Hero Zero, Trade, Intraday, Scalp, Sniper, Swing)"
    ),
    ALERT_SCANNER(
        title = "Alert Scanner Rules",
        description = "Triggered custom indicator, price, pattern, delta, and DSL scanner rules"
    ),
    PRICE_ALERTS(
        title = "Watchlist Price Alerts",
        description = "Instant alerts when a tracked instrument crosses your target price"
    ),
    SCAN_STATUS(
        title = "Background Scan Status",
        description = "Ongoing low-priority status updates while background market scans run"
    )
}

/**
 * Unified, persisted notification preferences covering the master "All Notifications" toggle,
 * every individual notification category (including Setup and Data Dash notifications),
 * Data Dash tier filters, and configurable preference ranges (win-probability range,
 * Data Dash / chain-score range, and active IST hours range).
 */
@Serializable
data class NotificationPreferences(
    val allNotificationsEnabled: Boolean = true,
    val notificationToneEnabled: Boolean = true,
    val tradeActivityEnabled: Boolean = true,
    val slTargetExitEnabled: Boolean = true,
    val newSignalsEnabled: Boolean = true,
    val signalOutcomesEnabled: Boolean = true,
    val setupNotificationsEnabled: Boolean = true,
    val dataDashNotificationsEnabled: Boolean = true,
    val alertScannerNotificationsEnabled: Boolean = true,
    val priceAlertsEnabled: Boolean = true,
    val scanStatusNotificationsEnabled: Boolean = true,
    // Preference range 1: Signal Win Probability Range (%)
    val signalWinProbRangeEnabled: Boolean = false,
    val minSignalWinProbPercent: Int = 55,
    val maxSignalWinProbPercent: Int = 100,
    // Preference range 2: Data Dash / Setup Chain Conviction Score Range (0..100)
    val dataDashScoreRangeEnabled: Boolean = false,
    val minDataDashScore: Int = 25,
    val maxDataDashScore: Int = 100,
    // Preference range 3: Active Notification Hours Window (IST 0..23)
    val activeHoursRangeEnabled: Boolean = false,
    val activeStartHourIst: Int = 9,
    val activeEndHourIst: Int = 16,
    // Data Dash 5-tier notification toggles
    val enabledDataDashTiers: Set<String> = ALL_DATA_DASH_TIERS
) {
    val enabledCategoryCount: Int
        get() = NotificationCategory.entries.count { isCategoryEnabled(it) }

    val totalCategoryCount: Int
        get() = NotificationCategory.entries.size

    fun isCategoryEnabled(category: NotificationCategory): Boolean = when (category) {
        NotificationCategory.TRADE_ACTIVITY -> tradeActivityEnabled
        NotificationCategory.SL_TARGET_EXITS -> slTargetExitEnabled
        NotificationCategory.NEW_SIGNALS -> newSignalsEnabled
        NotificationCategory.SIGNAL_OUTCOMES -> signalOutcomesEnabled
        NotificationCategory.SETUPS -> setupNotificationsEnabled
        NotificationCategory.DATA_DASH -> dataDashNotificationsEnabled
        NotificationCategory.ALERT_SCANNER -> alertScannerNotificationsEnabled
        NotificationCategory.PRICE_ALERTS -> priceAlertsEnabled
        NotificationCategory.SCAN_STATUS -> scanStatusNotificationsEnabled
    }

    fun withCategoryEnabled(category: NotificationCategory, enabled: Boolean): NotificationPreferences {
        val updated = when (category) {
            NotificationCategory.TRADE_ACTIVITY -> copy(tradeActivityEnabled = enabled)
            NotificationCategory.SL_TARGET_EXITS -> copy(slTargetExitEnabled = enabled)
            NotificationCategory.NEW_SIGNALS -> copy(newSignalsEnabled = enabled)
            NotificationCategory.SIGNAL_OUTCOMES -> copy(signalOutcomesEnabled = enabled)
            NotificationCategory.SETUPS -> copy(setupNotificationsEnabled = enabled)
            NotificationCategory.DATA_DASH -> copy(dataDashNotificationsEnabled = enabled)
            NotificationCategory.ALERT_SCANNER -> copy(alertScannerNotificationsEnabled = enabled)
            NotificationCategory.PRICE_ALERTS -> copy(priceAlertsEnabled = enabled)
            NotificationCategory.SCAN_STATUS -> copy(scanStatusNotificationsEnabled = enabled)
        }
        // Enabling any specific category also turns master switch on if it was off.
        return if (enabled && !updated.allNotificationsEnabled) {
            updated.copy(allNotificationsEnabled = true)
        } else {
            updated
        }
    }

    /** Turns all categories on or off together alongside the master toggle. */
    fun withAllNotifications(enabled: Boolean): NotificationPreferences = copy(
        allNotificationsEnabled = enabled,
        tradeActivityEnabled = enabled,
        slTargetExitEnabled = enabled,
        newSignalsEnabled = enabled,
        signalOutcomesEnabled = enabled,
        setupNotificationsEnabled = enabled,
        dataDashNotificationsEnabled = enabled,
        alertScannerNotificationsEnabled = enabled,
        priceAlertsEnabled = enabled,
        scanStatusNotificationsEnabled = enabled
    )

    fun toggleDataDashTier(tierName: String): NotificationPreferences {
        val normalized = tierName.trim().uppercase(Locale.US)
        val next = if (normalized in enabledDataDashTiers) {
            enabledDataDashTiers - normalized
        } else {
            enabledDataDashTiers + normalized
        }
        return copy(enabledDataDashTiers = next)
    }

    fun sanitized(): NotificationPreferences {
        val minProb = minSignalWinProbPercent.coerceIn(0, 100)
        val maxProb = maxSignalWinProbPercent.coerceIn(minProb, 100)
        val minScore = minDataDashScore.coerceIn(0, 100)
        val maxScore = maxDataDashScore.coerceIn(minScore, 100)
        val startHr = activeStartHourIst.coerceIn(0, 23)
        val endHr = activeEndHourIst.coerceIn(0, 23)
        val cleanTiers = enabledDataDashTiers
            .map { it.trim().uppercase(Locale.US) }
            .filter { it in ALL_DATA_DASH_TIERS }
            .toSet()
        return copy(
            minSignalWinProbPercent = minProb,
            maxSignalWinProbPercent = maxProb,
            minDataDashScore = minScore,
            maxDataDashScore = maxScore,
            activeStartHourIst = startHr,
            activeEndHourIst = endHr,
            enabledDataDashTiers = cleanTiers
        )
    }

    /**
     * Evaluates whether a notification for [category] should be dispatched given the active
     * master switch, per-category toggle, Data Dash tier filter, and enabled preference ranges.
     */
    fun shouldNotify(
        category: NotificationCategory,
        winProbabilityPercent: Int? = null,
        chainScoreAbs: Int? = null,
        dataDashTier: String? = null,
        currentHourIst: Int = currentIstHour()
    ): Boolean {
        val clean = sanitized()
        if (!clean.allNotificationsEnabled) return false
        if (!clean.isCategoryEnabled(category)) return false

        if (clean.activeHoursRangeEnabled && !isHourWithinRange(currentHourIst, clean.activeStartHourIst, clean.activeEndHourIst)) {
            return false
        }

        if (category == NotificationCategory.NEW_SIGNALS &&
            clean.signalWinProbRangeEnabled &&
            winProbabilityPercent != null
        ) {
            if (winProbabilityPercent !in clean.minSignalWinProbPercent..clean.maxSignalWinProbPercent) {
                return false
            }
        }

        if (category == NotificationCategory.DATA_DASH) {
            if (dataDashTier != null &&
                dataDashTier.trim().uppercase(Locale.US) !in clean.enabledDataDashTiers
            ) {
                return false
            }
        }

        if ((category == NotificationCategory.DATA_DASH || category == NotificationCategory.SETUPS) &&
            clean.dataDashScoreRangeEnabled &&
            chainScoreAbs != null
        ) {
            if (chainScoreAbs !in clean.minDataDashScore..clean.maxDataDashScore) {
                return false
            }
        }

        return true
    }

    companion object {
        private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
        val ALL_DATA_DASH_TIERS: Set<String> = setOf("HERO_ZERO", "TRADE", "INTRADAY", "SCALP", "SNIPER", "SWING")
        val ORDERED_DATA_DASH_TIERS: List<Pair<String, String>> = listOf(
            "HERO_ZERO" to "Hero Zero",
            "TRADE" to "Trade",
            "INTRADAY" to "Intraday",
            "SCALP" to "Scalp",
            "SNIPER" to "Sniper",
            "SWING" to "Swing"
        )
        val DEFAULT = NotificationPreferences()

        fun currentIstHour(nowMillis: Long = System.currentTimeMillis()): Int =
            Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE).hour

        fun isHourWithinRange(hour: Int, startHour: Int, endHour: Int): Boolean {
            val h = hour.coerceIn(0, 23)
            val s = startHour.coerceIn(0, 23)
            val e = endHour.coerceIn(0, 23)
            return if (s <= e) {
                h in s..e
            } else {
                // Overnight range (e.g., 21:00 to 06:00 for global/crypto sessions)
                h >= s || h <= e
            }
        }

        fun formatHour(hour: Int): String = String.format(Locale.US, "%02d:00", hour.coerceIn(0, 23))
    }
}
