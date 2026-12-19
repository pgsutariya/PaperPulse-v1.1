package com.example.widget

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val prefsRepository: TradingPreferencesRepository
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return runCatching {
            val activeBook = prefsRepository.activePaperBookFlow.first()
            val positions = tradingRepository.positions.first()
            val instruments = marketDataRepository.instruments.first()
            val snapshot = WidgetSnapshotStore.computeSnapshot(
                activeBook = activeBook,
                positions = positions,
                instruments = instruments
            )
            WidgetSnapshotStore.save(applicationContext, snapshot)
            PaperPulseWidgetProvider.pushUpdateToAllWidgets(applicationContext)
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "paperpulse_widget_periodic_refresh"
        private const val IMMEDIATE_WORK_NAME = "paperpulse_widget_immediate_refresh"

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(
                15L, TimeUnit.MINUTES
            ).build()
            runCatching {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun enqueueImmediate(context: Context) {
            val req = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    IMMEDIATE_WORK_NAME,
                    androidx.work.ExistingWorkPolicy.REPLACE,
                    req
                )
            }
        }
    }
}
