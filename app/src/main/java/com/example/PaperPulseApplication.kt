package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.data.alerts.AlertScannerService
import com.example.data.alerts.PriceAlertRepository
import com.example.data.engine.ExecutionEngine
import com.example.data.notifications.PriceBreakoutAudioMonitor
import com.example.data.notifications.TradeNotificationManager
import com.example.data.notifications.WebAudioCueEngine
import com.example.data.pattern.AutoPaperTradeCoordinator
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.scan.MarketScanScheduler
import com.example.data.scan.MarketScanService
import com.example.data.scan.ScheduledScanRunner
import com.example.data.signal.SignalRepository
import com.example.widget.PaperPulseWidgetProvider
import com.example.widget.WidgetRefreshWorker
import com.example.widget.WidgetSnapshotStore
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PaperPulseApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var executionEngine: Lazy<ExecutionEngine>

    @Inject
    lateinit var priceAlertRepository: Lazy<PriceAlertRepository>

    /**
     * Both services below subscribe to [com.example.data.signal.CandleAggregator] from their
     * constructors, so they only ever observe candles once Hilt has actually built them.
     * They used to be reachable from `SignalsViewModel` alone, which meant user alert rules and
     * pattern setups silently stopped being evaluated until the Signals screen had been opened
     * at least once per process. Resolving them lazily off the main thread keeps both genuinely
     * application-scoped without blocking cold start.
     */
    @Inject
    lateinit var patternSignalService: Lazy<PatternSignalService>

    @Inject
    lateinit var autoPaperTradeCoordinator: Lazy<AutoPaperTradeCoordinator>

    @Inject
    lateinit var alertScannerService: Lazy<AlertScannerService>

    @Inject
    lateinit var marketScanScheduler: Lazy<MarketScanScheduler>

    @Inject
    lateinit var scheduledScanRunner: Lazy<ScheduledScanRunner>

    @Inject
    lateinit var webAudioCueEngine: Lazy<WebAudioCueEngine>

    @Inject
    lateinit var priceBreakoutAudioMonitor: Lazy<PriceBreakoutAudioMonitor>

    @Inject
    lateinit var tradingPreferencesRepository: Lazy<TradingPreferencesRepository>

    @Inject
    lateinit var marketDataRepository: Lazy<MarketDataRepository>

    @Inject
    lateinit var tradingRepository: Lazy<TradingRepository>

    @Inject
    lateinit var signalRepository: Lazy<SignalRepository>

    @Inject
    lateinit var tradeNotificationManager: Lazy<TradeNotificationManager>

    @Inject
    lateinit var appScope: CoroutineScope

    /** Supplied to WorkManager so `@HiltWorker` workers can take constructor dependencies. */
    @Inject
    lateinit var workerFactory: Lazy<HiltWorkerFactory>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory.get())
            .build()

    override fun onCreate() {
        super.onCreate()
        installCrashBreadcrumbLogger()
        // Keep Application.onCreate() non-blocking so MainActivity delivers its first rendered
        // frame well within Android's 1000ms SurfaceSyncGroup window. All background engines,
        // WorkManager scheduling, and WebAudio warm-up initialize asynchronously off the UI thread.
        appScope.launch(Dispatchers.IO) {
            // Phase 1: Lightweight preferences & core order execution after first frame settles
            delay(750L)
            val prefsRepo = tradingPreferencesRepository.get()
            val sigRepo = signalRepository.get()
            val alertScanner = alertScannerService.get()
            val notifManager = tradeNotificationManager.get()

            appScope.launch {
                prefsRepo.rsiScannerFilterFlow.collect { config ->
                    sigRepo.updateRsiFilterConfig(config)
                    alertScanner.updateRsiFilterConfig(config)
                }
            }
            appScope.launch {
                prefsRepo.notificationPreferencesFlow.collect { prefs ->
                    notifManager.updateCachedPreferences(prefs)
                }
            }
            appScope.launch {
                prefsRepo.strictMtfConfluenceFlow.collect { enabled ->
                    alertScanner.updateStrictMtfConfluence(enabled)
                }
            }

            executionEngine.get().start()
            priceAlertRepository.get().startMonitoring()

            // Phase 2: Pattern & alert scanners after UI interaction window stabilizes
            delay(1_500L)
            patternSignalService.get().ensureStarted()
            autoPaperTradeCoordinator.get().ensureStarted()
            alertScanner.ensureStarted()
            scheduledScanRunner.get().startLiveBridge(appScope)

            // Phase 3: Periodic workers, audio cue engine & throttled widget updater
            delay(2_000L)
            priceBreakoutAudioMonitor.get().start()
            marketScanScheduler.get().ensureScheduled()
            WidgetRefreshWorker.schedulePeriodic(this@PaperPulseApplication)
            MarketScanService.startIfMarketOpen(this@PaperPulseApplication)
            webAudioCueEngine.get().warmUp()

            appScope.launch(Dispatchers.Default) {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                combine(
                    prefsRepo.activePaperBookFlow,
                    tradingRepository.get().positions,
                    marketDataRepository.get().instruments
                ) { book, positions, instruments ->
                    WidgetSnapshotStore.computeSnapshot(
                        activeBook = book,
                        positions = positions,
                        instruments = instruments
                    )
                }.sample(30_000L).collectLatest { snap ->
                    WidgetSnapshotStore.save(this@PaperPulseApplication, snap)
                    PaperPulseWidgetProvider.pushUpdateToAllWidgets(this@PaperPulseApplication)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runCatching { com.example.domain.zonex.ZonexMultiAssetEngine.clearChartCache() }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching { com.example.domain.zonex.ZonexMultiAssetEngine.clearChartCache() }
    }

    private fun installCrashBreadcrumbLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val trace = Log.getStackTraceString(throwable).take(4_000)
                Log.e("PaperPulseCrash", "Fatal uncaught exception on thread ${thread.name}: $trace")
                getSharedPreferences("paperpulse_crash_log", MODE_PRIVATE)
                    .edit()
                    .putLong("last_crash_at_ms", System.currentTimeMillis())
                    .putString("last_crash_thread", thread.name)
                    .putString("last_crash_trace", trace)
                    .commit()
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
