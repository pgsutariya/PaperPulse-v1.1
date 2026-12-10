package com.example.data.notifications

import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.domain.audio.AudioCueSettings
import com.example.domain.audio.BreakoutVolatilityAlert
import com.example.domain.audio.PriceBreakoutVolatilityDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-scoped monitor that watches live instrument quotes and triggers Web Audio API
 * sound alerts whenever LTP crosses intraday highs/lows or fires a rapid price volatility spike.
 */
@Singleton
class PriceBreakoutAudioMonitor @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    private val preferencesRepository: TradingPreferencesRepository,
    private val audioCueEngine: WebAudioCueEngine,
    private val appScope: CoroutineScope
) {
    private val detector = PriceBreakoutVolatilityDetector()
    private val started = AtomicBoolean(false)

    @Volatile
    private var latestSettings: AudioCueSettings = AudioCueSettings.DEFAULT

    private val _recentAlerts = MutableStateFlow<List<BreakoutVolatilityAlert>>(emptyList())
    val recentAlerts: StateFlow<List<BreakoutVolatilityAlert>> = _recentAlerts.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true)) return

        appScope.launch {
            preferencesRepository.audioCueSettingsFlow.collect { settings ->
                latestSettings = settings
            }
        }

        appScope.launch {
            marketDataRepository.instruments.collect { instruments ->
                val settings = latestSettings
                val now = System.currentTimeMillis()
                val cooldownMs = settings.breakoutCooldownSec.coerceIn(5, 600) * 1000L

                for (inst in instruments) {
                    val alerts = detector.onTick(
                        symbol = inst.symbol,
                        ltp = inst.ltp.toDouble(),
                        reportedDayHigh = inst.dayHigh.toDouble(),
                        reportedDayLow = inst.dayLow.toDouble(),
                        timestampMs = now,
                        volatilityThresholdPct = settings.volatilityThresholdPct,
                        cooldownMs = cooldownMs
                    )
                    if (alerts.isEmpty()) continue

                    _recentAlerts.update { existing ->
                        (alerts.reversed() + existing).take(12)
                    }

                    // Play the highest-priority triggered alert for this tick (breakout before volatility)
                    val cueToPlay = alerts.firstOrNull { settings.shouldPlay(it.event) }
                    if (cueToPlay != null) {
                        audioCueEngine.playForEvent(cueToPlay.event)
                    }
                }
            }
        }
    }
}
