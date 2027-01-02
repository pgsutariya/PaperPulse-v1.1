package com.example.data.scan

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.notifications.TradeNotificationManager
import com.example.domain.scan.ScanSchedule
import dagger.hilt.android.AndroidEntryPoint
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that scans every [ScanSchedule.CADENCE_MINUTES] minutes while a market is open.
 *
 * A foreground service is the only way to hold a five-minute cadence on current Android: WorkManager
 * will not schedule periodic work more often than every fifteen minutes, and the shortest tracked
 * setup tier expires in fifteen. The persistent notification is the price of that cadence, so the
 * service stands itself down the moment every scheduled market closes rather than idling overnight.
 */
@AndroidEntryPoint
class MarketScanService : Service() {

    @Inject
    lateinit var runner: ScheduledScanRunner

    @Inject
    lateinit var tradeNotificationManager: TradeNotificationManager

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e("MarketScanService", "Uncaught coroutine exception in MarketScanService", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val promoted = runCatching {
            startInForeground(ScanSchedule.statusLabel() ?: "Waiting for the next session")
        }.isSuccess
        if (!promoted) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) {
            loop = scope.launch { runLoop() }
        }
        // START_STICKY: if the process is killed mid-session, Android restarts the service and the
        // loop picks up at the next aligned tick.
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ enforces a 6-hour limit on dataSync foreground services and throws
        // RemoteServiceException if the service does not stop promptly when onTimeout fires.
        loop?.cancel()
        stopSelf(startId)
    }

    private suspend fun runLoop() {
        while (scope.isActive) {
            val now = System.currentTimeMillis()
            if (!ScanSchedule.shouldScan(now)) {
                // Every scheduled market is shut: give the notification back and let the
                // WorkManager watchdog restart us when a session next opens.
                stopSelf()
                return
            }
            val outcome = runCatching { runner.runOnce(now) }.getOrNull()
            updateNotification(statusFor(outcome))
            delay(ScanSchedule.millisUntilNextTick(System.currentTimeMillis()))
        }
    }

    private fun statusFor(outcome: ScheduledScanRunner.ScanOutcome?): String {
        val base = ScanSchedule.statusLabel() ?: "Waiting for the next session"
        if (outcome == null || outcome.skipped) return base
        return buildString {
            append("$base · ${outcome.symbolsScanned} symbols, ${outcome.setupsFound} setups")
            if (outcome.setupsTracked > 0) append(", ${outcome.setupsTracked} updates")
            if (outcome.chainsScored > 0) append(", ${outcome.chainsScored} chains")
        }
    }

    private fun startInForeground(status: String) {
        val notification = buildNotification(status)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(status: String) {
        if (!tradeNotificationManager.isScanStatusEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            val manager = androidx.core.app.NotificationManagerCompat.from(this)
            if (notificationsAllowed()) {
                manager.notify(NOTIFICATION_ID, buildNotification(status))
            }
        }
    }

    private fun notificationsAllowed(): Boolean =
        androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun buildNotification(status: String): Notification {
        val launch = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, MarketScanService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, TradeNotificationManager.CHANNEL_SCAN_STATUS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("PaperPulse scanning")
            .setContentText(status)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    override fun onDestroy() {
        loop?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 4711
        const val ACTION_STOP = "com.example.scan.STOP"

        /** Starts the service if a scheduled market is open; a no-op otherwise. */
        fun startIfMarketOpen(context: Context, nowMillis: Long = System.currentTimeMillis()) {
            if (!ScanSchedule.shouldScan(nowMillis)) return
            val intent = Intent(context, MarketScanService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, MarketScanService::class.java)) }
        }
    }
}
