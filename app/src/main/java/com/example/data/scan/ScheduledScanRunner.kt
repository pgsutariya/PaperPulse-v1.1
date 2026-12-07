package com.example.data.scan

import com.example.data.alerts.AlertScannerService
import com.example.data.notifications.TradeNotificationManager
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.MarketDataRepository
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.TradeSide
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.first
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Performs one scheduled scan: resolve the universe, evaluate the pattern detectors over it, run
 * the alert rules, and raise a pop-up for anything new.
 *
 * Deliberately built on [PatternSignalService] and [AlertScannerService] rather than re-running
 * detectors itself. Both already own deduplication, feed-health gating and persistence; a second
 * evaluation path would duplicate the first and drift from it.
 */
@Singleton
class ScheduledScanRunner @Inject constructor(
    private val patternSignalService: PatternSignalService,
    private val alertScannerService: AlertScannerService,
    private val marketDataRepository: MarketDataRepository,
    private val notificationManager: TradeNotificationManager
) {

    private val cycle = AtomicLong(0L)
    private val notified = LinkedHashSet<String>()

    /** What one scan did, for logging and for the service's status line. */
    data class ScanOutcome(
        val cycle: Long,
        val symbolsScanned: Int,
        val setupsFound: Int,
        val alertsFired: Int,
        val skipped: Boolean = false
    )

    /**
     * Runs a scan if any scheduled market is open.
     *
     * Returns a skipped outcome outside market hours rather than scanning anyway: evaluating stale
     * candles produces setups against prices nobody can trade.
     */
    suspend fun runOnce(nowMillis: Long = System.currentTimeMillis()): ScanOutcome {
        val n = cycle.incrementAndGet()
        if (!ScanSchedule.shouldScan(nowMillis)) {
            return ScanOutcome(n, symbolsScanned = 0, setupsFound = 0, alertsFired = 0, skipped = true)
        }

        val watchlist = runCatching {
            marketDataRepository.instruments.first().map { it.symbol }
        }.getOrDefault(emptyList())

        val universe = ScanUniverse.resolve(watchlist)
        val slice = ScanUniverse.slice(universe, n)

        val found = mutableListOf<PatternSignal>()
        for (symbol in slice) {
            val segment = ScanUniverse.defaultSegment(symbol)
            for (timeframe in SCAN_TIMEFRAMES) {
                val outcome = runCatching {
                    patternSignalService.evaluateClosedHistory(symbol, segment, timeframe)
                }.getOrNull() ?: continue
                found += outcome.emittedSignals
            }
        }

        val alerts = runCatching { alertScannerService.scanAllNow() }.getOrDefault(0)

        for (signal in found) {
            if (!markNotified(signal)) continue
            runCatching { notificationManager.notifySetup(titleFor(signal), bodyFor(signal)) }
        }

        return ScanOutcome(
            cycle = n,
            symbolsScanned = slice.size,
            setupsFound = found.size,
            alertsFired = alerts
        )
    }

    /**
     * True the first time a signal id is seen. The engine already deduplicates within its bar
     * window; this stops a *notification* repeating when a still-valid setup is re-emitted by a
     * later scan of the same bar.
     */
    private fun markNotified(signal: PatternSignal): Boolean {
        if (!notified.add(signal.id)) return false
        while (notified.size > MAX_NOTIFIED_IDS) {
            val oldest = notified.firstOrNull() ?: break
            notified.remove(oldest)
        }
        return true
    }

    private fun titleFor(signal: PatternSignal): String {
        val side = if (signal.side == TradeSide.LONG) "BUY" else "SELL"
        return "${signal.symbol} $side · ${signal.patternType.shortLabel} (${signal.timeframe.label})"
    }

    private fun bodyFor(signal: PatternSignal): String {
        val risk = abs(signal.entryPrice - signal.stopLoss)
        val r = { target: Double -> if (risk > 0.0) abs(target - signal.entryPrice) / risk else 0.0 }
        return buildString {
            append("Entry ${fmt(signal.entryPrice)} · SL ${fmt(signal.stopLoss)} (${fmt(risk)} pts)")
            append("\nT1 ${fmt(signal.target1)} (${rr(r(signal.target1))})")
            append(" · T2 ${fmt(signal.target2)} (${rr(r(signal.target2))})")
            if (signal.target3 != signal.target2) {
                append(" · T3 ${fmt(signal.target3)} (${rr(r(signal.target3))})")
            }
            append("\nConfidence ${signal.confidenceScore}")
            signal.reasons.firstOrNull()?.let { append(" · ").append(it) }
        }
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%,.2f", value)

    private fun rr(multiple: Double): String = String.format(Locale.US, "1:%.1f", multiple)

    companion object {
        /**
         * Timeframes evaluated per symbol. Kept short on purpose: each one is a full detector pass
         * over the symbol's closed history, and the detectors themselves decide which timeframes
         * they support, so adding more here mostly adds work that is immediately discarded.
         */
        val SCAN_TIMEFRAMES: List<Timeframe> = listOf(
            Timeframe.M5,
            Timeframe.M15,
            Timeframe.M30,
            Timeframe.H1
        )

        private const val MAX_NOTIFIED_IDS = 500
    }
}
