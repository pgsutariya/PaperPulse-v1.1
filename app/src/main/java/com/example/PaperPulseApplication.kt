package com.example

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.data.alerts.AlertScannerService
import com.example.data.alerts.PriceAlertRepository
import com.example.data.engine.ExecutionEngine
import com.example.data.notifications.TradeNotificationManager
import com.example.data.notifications.WebAudioCueEngine
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.scan.MarketScanScheduler
import com.example.data.scan.MarketScanService
import com.example.data.scan.ScheduledScanRunner
import com.example.data.signal.SignalRepository
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PaperPulseApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var executionEngine: ExecutionEngine

    @Inject
    lateinit var priceAlertRepository: PriceAlertRepository

    /**
     * Both services below subscribe to [com.example.data.signal.CandleAggregator] from their
     * constructors, so they only ever observe candles once Hilt has actually built them.
     * They used to be reachable from `SignalsViewModel` alone, which meant user alert rules and
     * pattern setups silently stopped being evaluated until the Signals screen had been opened
     * at least once per process. Injecting them here makes both genuinely application-scoped.
     */
    @Inject
    lateinit var patternSignalService: PatternSignalService

    @Inject
    lateinit var alertScannerService: AlertScannerService

    @Inject
    lateinit var marketScanScheduler: MarketScanScheduler

    @Inject
    lateinit var scheduledScanRunner: ScheduledScanRunner

    @Inject
    lateinit var webAudioCueEngine: WebAudioCueEngine

    @Inject
    lateinit var tradingPreferencesRepository: TradingPreferencesRepository

    @Inject
    lateinit var signalRepository: SignalRepository

    @Inject
    lateinit var tradeNotificationManager: TradeNotificationManager

    @Inject
    lateinit var appScope: CoroutineScope

    /** Supplied to WorkManager so `@HiltWorker` workers can take constructor dependencies. */
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        webAudioCueEngine.warmUp()
        executionEngine.start()
        priceAlertRepository.startMonitoring()
        patternSignalService.ensureStarted()
        alertScannerService.ensureStarted()
        appScope.launch {
            tradingPreferencesRepository.rsiScannerFilterFlow.collect { config ->
                signalRepository.updateRsiFilterConfig(config)
                alertScannerService.updateRsiFilterConfig(config)
            }
        }
        appScope.launch {
            tradingPreferencesRepository.notificationPreferencesFlow.collect { prefs ->
                tradeNotificationManager.updateCachedPreferences(prefs)
            }
        }
        scheduledScanRunner.startLiveBridge(appScope)
        // Register the watchdog, then start scanning straight away if a market is already open:
        // WorkManager's first periodic run can be up to its interval away.
        marketScanScheduler.ensureScheduled()
        MarketScanService.startIfMarketOpen(this)
    }
}
