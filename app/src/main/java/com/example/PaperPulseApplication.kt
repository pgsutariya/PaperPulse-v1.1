package com.example

import android.app.Application
import com.example.data.alerts.AlertScannerService
import com.example.data.alerts.PriceAlertRepository
import com.example.data.engine.ExecutionEngine
import com.example.data.pattern.PatternSignalService
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class PaperPulseApplication : Application() {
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

    override fun onCreate() {
        super.onCreate()
        executionEngine.start()
        priceAlertRepository.startMonitoring()
        patternSignalService.ensureStarted()
        alertScannerService.ensureStarted()
    }
}
