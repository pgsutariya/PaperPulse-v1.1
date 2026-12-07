package com.example.data.scan

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.domain.scan.ScanSchedule
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Watchdog for [MarketScanService], and the fallback scanner when that service cannot run.
 *
 * WorkManager will not schedule periodic work more often than every fifteen minutes, so this worker
 * is not the clock. Its job is to notice that a session has opened — or that the process was killed
 * mid-session — and start the service, which then ticks at the real cadence.
 *
 * It also performs one scan itself. If the user has denied the notification permission the
 * foreground service needs, this worker is the only scanner left, and a fifteen-minute cadence
 * covers the tiers that tolerate it rather than leaving the user with nothing.
 */
@HiltWorker
class MarketScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val runner: ScheduledScanRunner
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val now = System.currentTimeMillis()
        if (!ScanSchedule.shouldScan(now)) {
            // Nothing is trading. Success, not retry: a retry would burn the backoff window
            // waiting for a session that opens on its own schedule.
            return Result.success()
        }

        MarketScanService.startIfMarketOpen(applicationContext, now)

        return runCatching { runner.runOnce(now) }
            .fold(
                onSuccess = { Result.success() },
                // A failed scan is usually a transient feed or network problem; let WorkManager
                // back off and try again rather than dropping the session.
                onFailure = { Result.retry() }
            )
    }
}
