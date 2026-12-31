package com.example.domain.options

import com.example.domain.engine.OptionChainSnapshot
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Recorded Call & Put OI snapshot for a single strike at one 1-minute bucket. */
data class RecordedStrikeOi(
    val strikePrice: BigDecimal,
    val callOi: Long,
    val putOi: Long,
    val callOiChange: Long,
    val putOiChange: Long
) {
    val totalOi: Long get() = callOi + putOi
}

/** Single 1-minute bucket captured by [IntradayOptionRecorder]. */
data class IntradayOptionMinutePoint(
    val minuteBucket: Long,
    val timestampMillis: Long,
    val timeLabel: String,
    val spotPrice: Double,
    val atmStrike: BigDecimal,
    val straddlePremium: Double,
    val straddleVwap: Double,
    val straddleCumVolume: Long,
    val stranglePremium: Double,
    val strangleVwap: Double,
    val strangleCumVolume: Long,
    val strikes: Map<String, RecordedStrikeOi>
)

/**
 * Pure-Kotlin 1-minute local session recorder for:
 * - **Multi-Strike OI Evolution** (Call OI / Put OI / Total OI per strike over session minutes)
 * - **ATM Straddle & ±1 Strangle Combined Premium vs. Running Session VWAP**
 *
 * Uses delta cumulative volume (`ΔVol`) for true VWAP weighting and gracefully falls back to
 * TWAP (equal weight) when snapshots report flat or zero volume.
 */
object IntradayOptionRecorder {

    const val MAX_MINUTES_PER_SESSION = 375 // Full 6h15m NSE intraday session
    private val IST_HH_MM: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss", java.util.Locale.ENGLISH).withZone(ZoneId.of("Asia/Kolkata"))

    /**
     * Records [snapshot] into [history] bucketed by 1-minute intervals (`timestampMillis / 60_000L`).
     * Passing [forceNewPoint] = true appends even within the same minute (useful for manual snapshots).
     */
    fun recordSnapshot(
        history: List<IntradayOptionMinutePoint>,
        snapshot: OptionChainSnapshot,
        strikeHalfWindow: Int = 3,
        maxMinutes: Int = MAX_MINUTES_PER_SESSION,
        forceNewPoint: Boolean = false
    ): List<IntradayOptionMinutePoint> {
        val sortedRows = snapshot.rows.sortedBy { it.strikePrice }
        if (sortedRows.isEmpty()) return history

        val atmIdx = sortedRows.indexOfFirst { it.isAtm }
            .takeIf { it >= 0 }
            ?: sortedRows.indices.minByOrNull { abs(sortedRows[it].strikePrice.subtract(snapshot.spotPrice).toDouble()) }
            ?: (sortedRows.size / 2)

        val atmRow = sortedRows[atmIdx]
        val straddleCe = atmRow.call?.ltp?.toDouble() ?: 0.0
        val straddlePe = atmRow.put?.ltp?.toDouble() ?: 0.0
        val straddlePrem = straddleCe + straddlePe
        val straddleVol = (atmRow.call?.volume ?: 0L) + (atmRow.put?.volume ?: 0L)

        // ±1 strike strangle (falls back to ATM when chain edge is reached)
        val upperRow = sortedRows.getOrNull((atmIdx + 1).coerceAtMost(sortedRows.lastIndex)) ?: atmRow
        val lowerRow = sortedRows.getOrNull((atmIdx - 1).coerceAtLeast(0)) ?: atmRow
        val strangleCe = upperRow.call?.ltp?.toDouble() ?: 0.0
        val stranglePe = lowerRow.put?.ltp?.toDouble() ?: 0.0
        val stranglePrem = strangleCe + stranglePe
        val strangleVol = (upperRow.call?.volume ?: 0L) + (lowerRow.put?.volume ?: 0L)

        val start = (atmIdx - strikeHalfWindow).coerceAtLeast(0)
        val end = (atmIdx + strikeHalfWindow + 1).coerceAtMost(sortedRows.size)
        val strikeMap = LinkedHashMap<String, RecordedStrikeOi>()
        for (i in start until end) {
            val r = sortedRows[i]
            val key = r.strikePrice.stripTrailingZeros().toPlainString()
            strikeMap[key] = RecordedStrikeOi(
                strikePrice = r.strikePrice,
                callOi = r.call?.openInterest ?: 0L,
                putOi = r.put?.openInterest ?: 0L,
                callOiChange = r.call?.oiChange ?: 0L,
                putOiChange = r.put?.oiChange ?: 0L
            )
        }

        val bucket = snapshot.updatedAtMillis / 60_000L
        val timeLabel = IST_HH_MM.format(Instant.ofEpochMilli(snapshot.updatedAtMillis))
        val replaceLast = !forceNewPoint && history.isNotEmpty() && history.last().minuteBucket == bucket
        val priorHistory = if (replaceLast) history.dropLast(1) else history

        val straddleVwap = computeRunningVwap(
            prior = priorHistory.map { it.straddlePremium to it.straddleCumVolume },
            currentPrice = straddlePrem,
            currentCumVol = straddleVol
        )
        val strangleVwap = computeRunningVwap(
            prior = priorHistory.map { it.stranglePremium to it.strangleCumVolume },
            currentPrice = stranglePrem,
            currentCumVol = strangleVol
        )

        val newPoint = IntradayOptionMinutePoint(
            minuteBucket = bucket,
            timestampMillis = snapshot.updatedAtMillis,
            timeLabel = timeLabel,
            spotPrice = snapshot.spotPrice.toDouble(),
            atmStrike = atmRow.strikePrice,
            straddlePremium = straddlePrem,
            straddleVwap = straddleVwap,
            straddleCumVolume = straddleVol,
            stranglePremium = stranglePrem,
            strangleVwap = strangleVwap,
            strangleCumVolume = strangleVol,
            strikes = strikeMap
        )

        val combined = priorHistory + newPoint
        return if (combined.size > maxMinutes) combined.takeLast(maxMinutes) else combined
    }

    /**
     * Computes cumulative session VWAP using positive volume deltas (`ΔVol`), falling back
     * to simple cumulative mean (TWAP) whenever total delta volume is zero.
     */
    fun computeRunningVwap(
        prior: List<Pair<Double, Long>>,
        currentPrice: Double,
        currentCumVol: Long
    ): Double {
        if (prior.isEmpty()) return currentPrice
        val all = prior + (currentPrice to currentCumVol)
        var weightedSum = 0.0
        var totalWeight = 0.0
        var prevVol = 0L

        for ((idx, pair) in all.withIndex()) {
            val (px, cumVol) = pair
            val deltaVol = if (idx == 0) {
                cumVol.coerceAtLeast(0L)
            } else {
                (cumVol - prevVol).coerceAtLeast(0L)
            }
            prevVol = maxOf(prevVol, cumVol)
            if (deltaVol > 0L) {
                weightedSum += px * deltaVol.toDouble()
                totalWeight += deltaVol.toDouble()
            }
        }
        return if (totalWeight > 0.0) {
            weightedSum / totalWeight
        } else {
            all.map { it.first }.average()
        }
    }

    /** Returns sorted strike keys available across [history] for Multi-Strike OI plotting. */
    fun availableStrikeKeys(history: List<IntradayOptionMinutePoint>): List<String> {
        val latest = history.lastOrNull() ?: return emptyList()
        return latest.strikes.entries
            .sortedBy { it.value.strikePrice }
            .map { it.key }
    }
}
