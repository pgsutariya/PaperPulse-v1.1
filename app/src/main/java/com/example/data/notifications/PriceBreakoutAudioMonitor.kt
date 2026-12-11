package com.example.data.notifications

import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.domain.audio.AudioCueSettings
import com.example.domain.audio.BreakoutVolatilityAlert
import com.example.domain.audio.PriceBreakoutVolatilityDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-scoped monitor that watches live instrument ticks and triggers native audio
 * alerts whenever LTP crosses intraday highs/lows or fires a rapid price volatility spike.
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

        appScope.launch(Dispatchers.IO) {
            preferencesRepository.audioCueSettingsFlow.collect { settings ->
                latestSettings = settings
            }
        }

        appScope.launch(Dispatchers.Default) {
            marketDataRepository.ticks.collect { tick ->
                val settings = latestSettings
                val now = tick.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
                val cooldownMs = settings.breakoutCooldownSec.coerceIn(5, 600) * 1000L

                val alerts = detector.onTick(
                    symbol = tick.symbol,
                    ltp = tick.ltp.toDouble(),
                    reportedDayHigh = tick.dayHigh?.toDouble() ?: 0.0,
                    reportedDayLow = tick.dayLow?.toDouble() ?: 0.0,
                    timestampMs = now,
                    volatilityThresholdPct = settings.volatilityThresholdPct,
                    cooldownMs = cooldownMs
                )
                if (alerts.isEmpty()) return@collect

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
