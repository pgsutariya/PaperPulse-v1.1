package com.example.data.scan

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides when scheduled scans run.
 *
 * Two mechanisms, because neither is sufficient alone:
 *
 *  - [MarketScanService] is a foreground service that ticks every
 *    [com.example.domain.scan.ScanSchedule.CADENCE_MINUTES] minutes while a market is open. This is
 *    the only way to hold a five-minute cadence on modern Android, and the cadence is not
 *    decorative: the setup tracker's shortest tier expires fifteen minutes after arming, so a
 *    fifteen-minute scheduler would let setups appear and expire between two scans.
 *  - [MarketScanWorker] is a WorkManager periodic job whose floor is fifteen minutes. It is the
 *    watchdog: it starts the service when a session opens and restarts it after the process is
 *    killed, which a foreground service cannot do for itself.
 *
 * The service is therefore the clock and the worker is the ignition. If the user denies the
 * notification the service needs, the worker still scans at its own interval, with the tiers that
 * tolerate it.
 */
@Singleton
class MarketScanScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {

    /**
     * Registers the watchdog. Safe to call on every app start: [ExistingPeriodicWorkPolicy.KEEP]
     * leaves an already-scheduled job alone, so the cadence does not reset each launch.
     */
    fun ensureScheduled() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<MarketScanWorker>(
            WATCHDOG_INTERVAL_MINUTES, TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .addTag(TAG_SCAN)
            .build()

        runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    /** Stops the watchdog and any running scan. Used when the user turns scheduled scans off. */
    fun cancel() {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME) }
        MarketScanService.stop(context)
    }

    companion object {
        /** WorkManager's own minimum for periodic work; asking for less is silently rounded up. */
        const val WATCHDOG_INTERVAL_MINUTES = 15L
        const val UNIQUE_WORK_NAME = "paperpulse_market_scan"
        const val TAG_SCAN = "paperpulse_scan"
    }
}
