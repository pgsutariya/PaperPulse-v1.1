package com.example.domain.options

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Single intraday observation of the ATM Straddle combined premium (`CE LTP + PE LTP`) for one expiry.
 */
data class StraddlePoint(
    val timestampMillis: Long,
    val timeLabel: String,
    val atmStrike: BigDecimal,
    val ceLtp: BigDecimal,
    val peLtp: BigDecimal,
    val combinedPremium: BigDecimal
)

/**
 * Single intraday observation of the chain-wide Put-Call Ratio (`Total PE OI / Total CE OI`).
 */
data class PcrPoint(
    val timestampMillis: Long,
    val timeLabel: String,
    val totalCallOi: Long,
    val totalPutOi: Long,
    val pcr: Double
)

/**
 * Historical expiry snapshot metadata used by the Phase 5.4 Expired Options Backtest preview stub.
 */
data class HistoricalExpiryPreset(
    val underlying: String,
    val expiryLabel: String,
    val settlementDateIso: String,
    val entrySpot: BigDecimal,
    val settlementSpot: BigDecimal,
    val atmStrike: BigDecimal,
    val strikeStep: BigDecimal,
    val lotSize: Int
)

/**
 * Pure-Kotlin analytics utilities for options chain PCR, ATM straddle premium tracking,
 * and intraday time-series accumulation.
 */
object OptionsAnalyticsCalculator {

    private val IST_HH_MM: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss", java.util.Locale.ENGLISH).withZone(ZoneId.of("Asia/Kolkata"))

    /** Supported strike ladder counts for Phase 5.1 (configurable 32 / 64 / 128 strikes). */
    val SUPPORTED_STRIKE_COUNTS: List<Int> = listOf(32, 64, 128)

    /**
     * Computes per-strike Put-Call Ratio (`PE OI / CE OI`) for [row], or `null` when CE OI is zero.
     */
    fun strikePcr(row: OptionChainRow): Double? {
        val ceOi = row.call?.openInterest ?: 0L
        val peOi = row.put?.openInterest ?: 0L
        if (ceOi <= 0L) return null
        return peOi.toDouble() / ceOi.toDouble()
    }

    /**
     * Extracts the ATM straddle point (`ATM CE LTP + ATM PE LTP`) from [snapshot], or `null` if
     * either ATM leg is missing.
     */
    fun straddlePointFromSnapshot(snapshot: OptionChainSnapshot): StraddlePoint? {
        val atmRow = snapshot.rows.firstOrNull { it.isAtm }
            ?: snapshot.rows.minByOrNull { it.strikePrice.subtract(snapshot.spotPrice).abs() }
            ?: return null
        val ce = atmRow.call?.ltp ?: return null
        val pe = atmRow.put?.ltp ?: return null
        val combined = ce.add(pe).setScale(2, RoundingMode.HALF_UP)
        return StraddlePoint(
            timestampMillis = snapshot.updatedAtMillis,
            timeLabel = formatIstTime(snapshot.updatedAtMillis),
            atmStrike = atmRow.strikePrice,
            ceLtp = ce.setScale(2, RoundingMode.HALF_UP),
            peLtp = pe.setScale(2, RoundingMode.HALF_UP),
            combinedPremium = combined
        )
    }

    /**
     * Extracts a chain-wide [PcrPoint] (`totalPutOi / totalCallOi`) from [snapshot].
     */
    fun pcrPointFromSnapshot(snapshot: OptionChainSnapshot): PcrPoint {
        val pcr = if (snapshot.totalCallOi > 0L) {
            snapshot.totalPutOi.toDouble() / snapshot.totalCallOi.toDouble()
        } else {
            snapshot.pcr
        }
        return PcrPoint(
            timestampMillis = snapshot.updatedAtMillis,
            timeLabel = formatIstTime(snapshot.updatedAtMillis),
            totalCallOi = snapshot.totalCallOi,
            totalPutOi = snapshot.totalPutOi,
            pcr = pcr
        )
    }

    /**
     * Appends [point] to [history] while deduplicating identical timestamps and capping size at [maxPoints].
     */
    fun appendStraddlePoint(
        history: List<StraddlePoint>,
        point: StraddlePoint,
        maxPoints: Int = 120
    ): List<StraddlePoint> {
        val updated = if (history.isNotEmpty() && history.last().timestampMillis == point.timestampMillis) {
            history.dropLast(1) + point
        } else {
            history + point
        }
        return if (updated.size > maxPoints) updated.takeLast(maxPoints) else updated
    }

    /**
     * Appends [point] to [history] while deduplicating identical timestamps and capping size at [maxPoints].
     */
    fun appendPcrPoint(
        history: List<PcrPoint>,
        point: PcrPoint,
        maxPoints: Int = 120
    ): List<PcrPoint> {
        val updated = if (history.isNotEmpty() && history.last().timestampMillis == point.timestampMillis) {
            history.dropLast(1) + point
        } else {
            history + point
        }
        return if (updated.size > maxPoints) updated.takeLast(maxPoints) else updated
    }

    fun formatIstTime(epochMillis: Long): String =
        IST_HH_MM.format(Instant.ofEpochMilli(epochMillis))
}
