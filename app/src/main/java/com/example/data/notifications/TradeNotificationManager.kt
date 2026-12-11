package com.example.data.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.TradingPreferencesRepository
import com.example.domain.audio.AudioCueEvent
import com.example.domain.notifications.NotificationCategory
import com.example.domain.notifications.NotificationPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TradeNotificationManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsRepository: TradingPreferencesRepository,
    private val audioCueEngine: WebAudioCueEngine
) {
    private val nextId = AtomicInteger(1000)

    @Volatile
    private var cachedPreferences: NotificationPreferences = NotificationPreferences.DEFAULT

    init {
        ensureChannels()
    }

    /** Updated continuously by [com.example.PaperPulseApplication] for instant non-suspend checks. */
    fun updateCachedPreferences(preferences: NotificationPreferences) {
        cachedPreferences = preferences.sanitized()
    }

    fun isScanStatusEnabled(): Boolean =
        cachedPreferences.shouldNotify(NotificationCategory.SCAN_STATUS)

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val tradeChannel = NotificationChannel(
                CHANNEL_TRADE_ACTIVITY,
                "Trade Activity & Executions",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Order fills, pending order updates, position averaging, SL/TSL/Target hits, and auto square-off."
            }
            val signalChannel = NotificationChannel(
                CHANNEL_SIGNALS,
                "Trade Signals & Targets",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "New strategy signals, BTST/STBT setups, and signal Target/SL alerts."
            }
            val priceAlertChannel = NotificationChannel(
                CHANNEL_PRICE_ALERTS,
                "Watchlist Price Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Instant alerts when a Watchlist symbol hits your target price."
            }
            val setupChannel = NotificationChannel(
                CHANNEL_SETUPS,
                "Setup Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Pop-up alerts when a background scan finds or advances a pattern setup."
                enableVibration(true)
            }
            val dataDashChannel = NotificationChannel(
                CHANNEL_DATA_DASH,
                "Data Dash Option-Chain Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Option-chain & F&O 5-tier setup alerts (Trade, Intraday, Scalp, Sniper, Swing)."
                enableVibration(true)
            }
            val alertScannerChannel = NotificationChannel(
                CHANNEL_ALERT_SCANNER,
                "Alert Scanner Rules",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Triggered declarative indicator, price, pattern, delta, and DSL scanner rules."
                enableVibration(true)
            }
            val scanChannel = NotificationChannel(
                CHANNEL_SCAN_STATUS,
                "Background Scanning",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "The quiet ongoing notice shown while PaperPulse scans in the background."
                setShowBadge(false)
            }
            manager.createNotificationChannel(tradeChannel)
            manager.createNotificationChannel(signalChannel)
            manager.createNotificationChannel(priceAlertChannel)
            manager.createNotificationChannel(setupChannel)
            manager.createNotificationChannel(dataDashChannel)
            manager.createNotificationChannel(alertScannerChannel)
            manager.createNotificationChannel(scanChannel)
        }
    }

    fun hasSystemPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private suspend fun latestPreferences(): NotificationPreferences =
        runCatching { prefsRepository.getNotificationPreferences() }
            .getOrElse { cachedPreferences }
            .also { cachedPreferences = it }

    suspend fun notifyTradeActivity(
        title: String,
        body: String,
        cueEvent: AudioCueEvent? = inferTradeCue(title)
    ) {
        val prefs = latestPreferences()
        val category = if (isExitNotification(title, cueEvent)) {
            NotificationCategory.SL_TARGET_EXITS
        } else {
            NotificationCategory.TRADE_ACTIVITY
        }
        if (!prefs.shouldNotify(category)) return
        if (prefs.notificationToneEnabled) {
            cueEvent?.let { audioCueEngine.playForEvent(it) }
        }
        post(
            channelId = CHANNEL_TRADE_ACTIVITY,
            title = title,
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH,
            silent = !prefs.notificationToneEnabled
        )
    }

    suspend fun notifySignalEvent(
        title: String,
        body: String,
        cueEvent: AudioCueEvent? = AudioCueEvent.SIGNAL_OUTCOME,
        winProbabilityPercent: Int? = null,
        isOutcome: Boolean = cueEvent == AudioCueEvent.SIGNAL_OUTCOME
    ) {
        val prefs = latestPreferences()
        val category = if (isOutcome) {
            NotificationCategory.SIGNAL_OUTCOMES
        } else {
            NotificationCategory.NEW_SIGNALS
        }
        if (!prefs.shouldNotify(category = category, winProbabilityPercent = winProbabilityPercent)) return
        if (prefs.notificationToneEnabled) {
            cueEvent?.let { audioCueEngine.playForEvent(it, winProbabilityPercent = winProbabilityPercent) }
        }
        post(
            channelId = CHANNEL_SIGNALS,
            title = title,
            body = body,
            priority = NotificationCompat.PRIORITY_DEFAULT,
            silent = !prefs.notificationToneEnabled
        )
    }

    fun notifyPriceAlert(title: String, body: String) {
        val prefs = cachedPreferences
        if (!prefs.shouldNotify(NotificationCategory.PRICE_ALERTS)) return
        if (prefs.notificationToneEnabled) {
            audioCueEngine.playForEvent(AudioCueEvent.HIGH_PROB_SIGNAL)
        }
        post(
            channelId = CHANNEL_PRICE_ALERTS,
            title = title,
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH,
            silent = !prefs.notificationToneEnabled
        )
    }

    /**
     * Heads-up pop-up for a pattern or tracked setup found by a scheduled scan.
     */
    suspend fun notifySetup(
        title: String,
        body: String,
        confidencePercent: Int? = null,
        chainScoreAbs: Int? = null
    ) {
        val prefs = latestPreferences()
        if (!prefs.shouldNotify(category = NotificationCategory.SETUPS, chainScoreAbs = chainScoreAbs)) return
        if (prefs.notificationToneEnabled) {
            audioCueEngine.playForEvent(
                event = AudioCueEvent.HIGH_PROB_SIGNAL,
                winProbabilityPercent = confidencePercent
            )
        }
        post(
            channelId = CHANNEL_SETUPS,
            title = title,
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH,
            silent = !prefs.notificationToneEnabled
        )
    }

    /**
     * Heads-up pop-up for a Data Dash option-chain / F&O 5-tier setup event.
     */
    suspend fun notifyDataDash(
        title: String,
        body: String,
        tierName: String? = null,
        chainScoreAbs: Int? = null
    ) {
        val prefs = latestPreferences()
        if (!prefs.shouldNotify(
                category = NotificationCategory.DATA_DASH,
                chainScoreAbs = chainScoreAbs,
                dataDashTier = tierName
            )
        ) return
        if (prefs.notificationToneEnabled) {
            audioCueEngine.playForEvent(
                event = AudioCueEvent.HIGH_PROB_SIGNAL,
                winProbabilityPercent = chainScoreAbs
            )
        }
        post(
            channelId = CHANNEL_DATA_DASH,
            title = title,
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH,
            silent = !prefs.notificationToneEnabled
        )
    }

    /**
     * Heads-up alert for a triggered custom Alert Scanner rule.
     */
    suspend fun notifyAlertScanner(
        title: String,
        body: String
    ) {
        val prefs = latestPreferences()
        if (!prefs.shouldNotify(NotificationCategory.ALERT_SCANNER)) return
        if (prefs.notificationToneEnabled) {
            audioCueEngine.playForEvent(AudioCueEvent.HIGH_PROB_SIGNAL)
        }
        post(
            channelId = CHANNEL_ALERT_SCANNER,
            title = title,
            body = body,
            priority = NotificationCompat.PRIORITY_HIGH,
            silent = !prefs.notificationToneEnabled
        )
    }

    private fun isExitNotification(title: String, cueEvent: AudioCueEvent?): Boolean {
        if (cueEvent == AudioCueEvent.TARGET_HIT || cueEvent == AudioCueEvent.STOP_LOSS_HIT) return true
        val normalized = title.lowercase(Locale.US)
        return "target" in normalized || "stop" in normalized || "sl" in normalized || "square-off" in normalized
    }

    private fun inferTradeCue(title: String): AudioCueEvent? {
        val normalized = title.lowercase(Locale.US)
        return when {
            "target" in normalized -> AudioCueEvent.TARGET_HIT
            "stop" in normalized || "sl" in normalized || "square-off" in normalized || "rejected" in normalized ->
                AudioCueEvent.STOP_LOSS_HIT
            "executed" in normalized || "filled" in normalized || "averaged" in normalized ->
                AudioCueEvent.ORDER_FILLED
            else -> null
        }
    }

    private fun post(
        channelId: String,
        title: String,
        body: String,
        priority: Int,
        silent: Boolean = false
    ) {
        if (!hasSystemPermission()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(priority)
                .setSilent(silent)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            NotificationManagerCompat.from(context).notify(nextId.incrementAndGet(), notification)
        }
    }

    companion object {
        const val CHANNEL_TRADE_ACTIVITY = "paperpulse_trade_activity"
        const val CHANNEL_SIGNALS = "paperpulse_signals"
        const val CHANNEL_PRICE_ALERTS = "paperpulse_price_alerts"
        const val CHANNEL_SETUPS = "paperpulse_setups"
        const val CHANNEL_DATA_DASH = "paperpulse_data_dash"
        const val CHANNEL_ALERT_SCANNER = "paperpulse_alert_scanner"
        const val CHANNEL_SCAN_STATUS = "paperpulse_scan_status"
    }
}
