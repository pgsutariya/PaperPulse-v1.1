package com.example.domain.caveman

import com.example.domain.analysis.BreadthConfluenceBadge
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.InstitutionalCandleFilters
import com.example.domain.signal.Candle
import com.example.domain.signal.MtfConfluenceResult
import com.example.domain.signal.MtfConfluenceStatus
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Status tier summarizing how many of the 7 universal Caveman rules passed. */
enum class CavemanGateTier(val label: String) {
    READY("READY"),
    CAUTION("CAUTION"),
    SKIP("SKIP")
}

/** One rule line inside the 7/7 Caveman Pre-Trade Gate. */
data class CavemanCheckItem(
    val index: Int,
    val title: String,
    val passed: Boolean,
    val detail: String,
    val cavemanHint: String
)

/** Evaluated 7/7 Caveman Pre-Trade Gate result for a Signal or Order Ticket draft. */
data class CavemanGateResult(
    val checks: List<CavemanCheckItem>,
    val passedCount: Int,
    val totalCount: Int = 7,
    val caveat: String? = null
) {
    val isAllClear: Boolean get() = passedCount == totalCount
    val badgeLabel: String get() = "Cave $passedCount/$totalCount"
    val tier: CavemanGateTier
        get() = when {
            passedCount >= 6 -> CavemanGateTier.READY
            passedCount >= 4 -> CavemanGateTier.CAUTION
            else -> CavemanGateTier.SKIP
        }
}

/** Inputs for the 1% Shiny Rock Position Sizer. */
data class ShinyRockSizingInput(
    val capital: BigDecimal,
    val riskPercent: Double = 1.0,
    val entryPrice: BigDecimal,
    val stopLossPrice: BigDecimal,
    val lotSize: Int = 1,
    val isOption: Boolean = false,
    val underlyingEntry: Double? = null,
    val underlyingStopLoss: Double? = null,
    val optionDelta: Double = 0.50,
    val availableMargin: BigDecimal? = null
)

/** Output from the 1% Shiny Rock Position Sizer, capped by cash/margin and rounded to lots. */
data class ShinyRockSizingResult(
    val maxRiskAmount: BigDecimal,
    val riskPerUnit: BigDecimal,
    val rawUnitsByRisk: Int,
    val unitsCappedByCapital: Int,
    val recommendedQty: Int,
    val recommendedLots: Int,
    val estimatedNotional: BigDecimal,
    val actualRiskAmount: BigDecimal,
    val actualRiskPercent: Double,
    val wasCappedByCapital: Boolean,
    val isOptionTranslated: Boolean,
    val optionTranslatedSlMove: Double? = null,
    val explanation: String
) {
    val isValid: Boolean get() = recommendedQty > 0 && riskPerUnit > BigDecimal.ZERO
}

/** Daily pre-market readiness & 2% Daily Loss Lock check-in. */
@Serializable
data class DailyTribeCheck(
    val dateIst: String,
    val mentalStateScore: Int = 8,
    val hasDangerNews: Boolean = false,
    val dangerWeatherNote: String = "",
    val maxDailyLossPct: Double = 2.0,
    val checkedAtMillis: Long = 0L
) {
    val isMentalReady: Boolean get() = mentalStateScore >= 7
}

/** Per-trade Cave Painting notes, planned risk (for R-multiple), and rule-break tag. */
@Serializable
data class CavePaintingTradeNote(
    val tradeId: String,
    val setupType: String = "",
    val plannedRiskAmount: Double? = null,
    val whyEntered: String = "",
    val feltDuringTrade: String = "",
    val ruleBreakFlag: String = "",
    val updatedAtMillis: Long = 0L
)

/** Persisted DataStore JSON container for Daily Tribe Checks and per-trade Cave Painting notes. */
@Serializable
data class CavemanJournalStore(
    val dailyChecks: Map<String, DailyTribeCheck> = emptyMap(),
    val tradeNotes: Map<String, CavePaintingTradeNote> = emptyMap()
) {
    fun sanitized(): CavemanJournalStore = copy(
        dailyChecks = dailyChecks.entries
            .sortedByDescending { it.key }
            .take(60)
            .associate { it.key to it.value },
        tradeNotes = tradeNotes.entries
            .sortedByDescending { it.value.updatedAtMillis }
            .take(400)
            .associate { it.key to it.value }
    )
}

/** Real-time 2% Daily Loss Lock status derived from today's realized P&L. */
data class DailyLossLockStatus(
    val dateIst: String,
    val maxLossLimitAmount: Double,
    val todayNetPnl: Double,
    val lossUsedPct: Double,
    val isLocked: Boolean,
    val mentalScoreOk: Boolean,
    val hasDangerNews: Boolean,
    val headline: String
)

/** Pure-Kotlin implementation of the Caveman trading strategy gate, sizer, and journal math. */
object CavemanTradingEngine {

    val SETUP_TYPES = listOf("Floor Bounce", "Fakeout Sweep", "Breakout", "Roof Short", "VWAP Pullback")
    val RULE_BREAK_FLAGS = listOf("Clean", "Chased FOMO", "Moved SL", "Over-Risked", "Early Exit", "Revenge")

    /**
     * Evaluates the **7/7 Universal Caveman Pre-Trade Gate** from live levels, candles, breadth,
     * risk math, and reward-to-risk ratio. Works cleanly even when partial inputs are available.
     */
    fun evaluateGate(
        isLong: Boolean,
        segment: MarketSegment,
        entryPrice: Double,
        stopLossPrice: Double?,
        targetPrice: Double?,
        quantity: Int,
        capital: Double,
        candles: List<Candle>,
        reasons: List<String> = emptyList(),
        mtfResult: MtfConfluenceResult? = null,
        breadthBadge: BreadthConfluenceBadge? = null,
        isOption: Boolean = false
    ): CavemanGateResult {
        val safeEntry = if (entryPrice > 0.0) entryPrice else candles.lastOrNull()?.close ?: 0.0
        val recent = if (candles.size > 40) candles.takeLast(40) else candles
        val boxSource = if (recent.size >= 6) recent.dropLast(1) else recent
        val caveHigh = boxSource.maxOfOrNull { it.high } ?: 0.0
        val caveLow = boxSource.minOfOrNull { it.low } ?: 0.0
        val caveRange = (caveHigh - caveLow).coerceAtLeast(0.0)
        val hasValidCave = boxSource.size >= 4 && caveRange > 0.0

        // 1. Big Cave Mapped (prior High / Low box exists)
        val check1 = CavemanCheckItem(
            index = 1,
            title = "Big Cave Mapped",
            passed = hasValidCave,
            detail = if (hasValidCave) {
                "Floor ${fmtPrice(caveLow)} · Roof ${fmtPrice(caveHigh)}"
            } else {
                "Need ≥ 4 bars to map cave floor/roof"
            },
            cavemanHint = "Mark yesterday's / swing high and low before hunting."
        )

        // 2. Tribe Direction Known (MTF alignment, simple EMA slope, or HH/HL structure)
        val emaDirAligned: Boolean? = if (recent.size >= 12) {
            val fast = emaLast(recent.map { it.close }, 9)
            val slow = emaLast(recent.map { it.close }, 21.coerceAtMost(recent.size))
            if (isLong) fast >= slow else fast <= slow
        } else null
        val mtfAligned = when (mtfResult?.status) {
            MtfConfluenceStatus.ALIGNED -> true
            MtfConfluenceStatus.COUNTER_TREND -> false
            else -> null
        }
        val breadthBlocks = breadthBadge?.passesFilter == false
        val directionPassed = when {
            breadthBlocks -> false
            mtfAligned != null -> mtfAligned
            emaDirAligned != null -> emaDirAligned
            else -> true
        }
        val dirDetail = when {
            breadthBlocks -> breadthBadge?.shortLabel ?: "Heavyweights oppose trade"
            mtfAligned == true -> mtfResult?.label ?: "HTF + LTF aligned"
            mtfAligned == false -> mtfResult?.label ?: "Timeframes disagree"
            emaDirAligned == true -> if (isLong) "Bull tribe leads (9 ≥ 21 EMA)" else "Bear tribe leads (9 ≤ 21 EMA)"
            emaDirAligned == false -> if (isLong) "Fighting Bear tribe (9 < 21 EMA)" else "Fighting Bull tribe (9 > 21 EMA)"
            else -> "Waiting for more bars"
        }
        val check2 = CavemanCheckItem(
            index = 2,
            title = "Tribe Direction",
            passed = directionPassed,
            detail = dirDetail,
            cavemanHint = "Ride with Bulls in uptrend or Bears in downtrend; avoid traps."
        )

        // 3. Price at the Wall (not floating in dead middle 35%-65% of the cave)
        val posInCave = if (hasValidCave && safeEntry > 0.0) {
            ((safeEntry - caveLow) / caveRange).coerceIn(-0.5, 1.5)
        } else {
            null
        }
        val atWallPassed = when {
            posInCave == null -> false
            isLong -> posInCave <= 0.38 || posInCave >= 0.98 // Near floor bounce OR clean roof breakout
            else -> posInCave >= 0.62 || posInCave <= 0.02   // Near roof short OR clean floor breakdown
        }
        val wallDetail = when {
            posInCave == null -> "No cave box mapped yet"
            posInCave in 0.38..0.62 -> "Price in middle of cave (${(posInCave * 100).toInt()}%) — sit on hands"
            posInCave > 0.98 -> "Roof breakout zone (${(posInCave * 100).toInt()}%)"
            posInCave < 0.02 -> "Floor breakdown zone (${(posInCave * 100).toInt()}%)"
            isLong && posInCave <= 0.38 -> "Near floor (${(posInCave * 100).toInt()}% of cave)"
            !isLong && posInCave >= 0.62 -> "Near roof (${(posInCave * 100).toInt()}% of cave)"
            else -> "Far side of cave (${(posInCave * 100).toInt()}%) — chasing"
        }
        val check3 = CavemanCheckItem(
            index = 3,
            title = "Price at the Wall",
            passed = atWallPassed,
            detail = wallDetail,
            cavemanHint = "Never hunt in the middle of the cave; wait for floor, roof, or break."
        )

        // 4. Trap or Footprint Confirmed (Hammer / Shooting Star / PDH-PDL Sweep / reason hint)
        val lastBar = recent.lastOrNull()
        val hasFootprintCandle = if (lastBar != null) {
            if (isLong) InstitutionalCandleFilters.isHammer(lastBar, 0.45)
            else InstitutionalCandleFilters.isShootingStar(lastBar, 0.45)
        } else false
        val hasSweep = if (hasValidCave && lastBar != null) {
            if (isLong) lastBar.low < caveLow && lastBar.close >= caveLow
            else lastBar.high > caveHigh && lastBar.close <= caveHigh
        } else false
        val reasonSignalsFootprint = reasons.any { r ->
            val low = r.lowercase()
            low.contains("hammer") || low.contains("pin bar") || low.contains("shooting star") ||
                low.contains("sweep") || low.contains("fakeout") || low.contains("rejection") ||
                low.contains("engulfing") || low.contains("spring") || low.contains("upthrust") ||
                low.contains("trap")
        }
        val footprintPassed = hasSweep || hasFootprintCandle || reasonSignalsFootprint
        val footprintDetail = when {
            hasSweep -> if (isLong) "Bullish floor sweep & snap-back" else "Bearish roof sweep & slam"
            hasFootprintCandle -> if (isLong) "Hammer rejection footprint" else "Shooting Star rejection footprint"
            reasonSignalsFootprint -> "Signal confirmed rejection/sweep pattern"
            else -> "No Hammer, Shooting Star, or sweep yet"
        }
        val check4 = CavemanCheckItem(
            index = 4,
            title = "Trap / Footprint",
            passed = footprintPassed,
            detail = footprintDetail,
            cavemanHint = "Wait for fakeout wick or clean rejection candle before swinging."
        )

        // 5. Volume & VWAP Agree (handles spot index / FX tick volume honestly)
        val vols = recent.map { it.volume }.filter { it > 0.0 }
        val hasVolume = vols.size >= 5
        val volRatio = if (hasVolume && lastBar != null && lastBar.volume > 0.0) {
            val avgVol = vols.dropLast(1).average()
            if (avgVol > 0.0) lastBar.volume / avgVol else 1.0
        } else null
        val vwap = computeSessionVwap(recent)
        val vwapOk = if (vwap != null && safeEntry > 0.0) {
            if (isLong) safeEntry >= vwap * 0.999 else safeEntry <= vwap * 1.001
        } else null
        val reasonConfirmsVol = reasons.any { r ->
            val low = r.lowercase()
            low.contains("vwap") || low.contains("volume") || low.contains("rvol") || low.contains("absorption")
        }
        val volVwapPassed = when {
            vwapOk == false -> false
            volRatio != null && volRatio >= 1.1 -> true
            vwapOk == true && (volRatio == null || volRatio >= 0.85) -> true
            reasonConfirmsVol -> true
            segment == MarketSegment.FOREX -> true // FX uses tick volume only
            else -> false
        }
        val volDetail = buildString {
            when (vwapOk) {
                true -> append(if (isLong) "Above VWAP" else "Below VWAP")
                false -> append(if (isLong) "Below VWAP (against Bulls)" else "Above VWAP (against Bears)")
                null -> append("VWAP n/a")
            }
            if (volRatio != null) {
                append(" · Vol ${"%.1f".format(volRatio)}x")
            } else if (segment == MarketSegment.FOREX) {
                append(" · Tick vol")
            }
        }
        val check5 = CavemanCheckItem(
            index = 5,
            title = "Volume & VWAP",
            passed = volVwapPassed,
            detail = volDetail,
            cavemanHint = "Buy above VWAP & sell below VWAP when the crowd stampedes."
        )

        // 6. 1% Shiny Rock Risk Math
        val riskPerUnit = if (stopLossPrice != null && stopLossPrice > 0.0 && safeEntry > 0.0) {
            if (isLong) safeEntry - stopLossPrice else stopLossPrice - safeEntry
        } else null
        val validRiskPerUnit = riskPerUnit?.takeIf { it > 0.0 }
        val riskAmt = if (validRiskPerUnit != null && quantity > 0) validRiskPerUnit * quantity else null
        val riskPct = if (riskAmt != null && capital > 0.0) (riskAmt / capital) * 100.0 else null
        val rockPassed = validRiskPerUnit != null && (riskPct == null || riskPct <= 1.05)
        val rockDetail = when {
            validRiskPerUnit == null -> "Set a valid Safety Stick (SL)"
            riskPct == null -> "Risk/unit ${fmtPrice(validRiskPerUnit)} (enter capital/qty)"
            riskPct <= 1.05 -> "Risk ${"%.2f".format(riskPct)}% of pile (≤ 1% rule)"
            else -> "Risk ${"%.2f".format(riskPct)}% exceeds 1% cap"
        }
        val check6 = CavemanCheckItem(
            index = 6,
            title = "1% Shiny Rock Math",
            passed = rockPassed,
            detail = rockDetail,
            cavemanHint = "Cap max loss at 1% of capital with a hard Safety Stick stop-loss."
        )

        // 7. 1:2 Minimum Reward Ratio
        val rewardPerUnit = if (targetPrice != null && targetPrice > 0.0 && safeEntry > 0.0) {
            if (isLong) targetPrice - safeEntry else safeEntry - targetPrice
        } else null
        val rrRatio = if (validRiskPerUnit != null && rewardPerUnit != null && rewardPerUnit > 0.0) {
            rewardPerUnit / validRiskPerUnit
        } else null
        val rrPassed = rrRatio != null && rrRatio >= 2.0
        val rrDetail = when {
            rrRatio == null -> "Set both SL and Target"
            rrPassed -> "R:R 1:${"%.2f".format(rrRatio)} (meets 1:2)"
            else -> "R:R 1:${"%.2f".format(rrRatio)} (below 1:2 target)"
        }
        val check7 = CavemanCheckItem(
            index = 7,
            title = "1:2 Reward Ratio",
            passed = rrPassed,
            detail = rrDetail,
            cavemanHint = "Aim to win at least 2 rocks for every 1 rock risked."
        )

        val checks = listOf(check1, check2, check3, check4, check5, check6, check7)
        val caveat = if (isOption) {
            "Options rule: verify cave floor/roof & SL on the underlying Futures/Spot chart."
        } else null

        return CavemanGateResult(
            checks = checks,
            passedCount = checks.count { it.passed },
            totalCount = checks.size,
            caveat = caveat
        )
    }

    /**
     * Exact **1% Shiny Rock Position Sizer**.
     *
     * Supports:
     * - Standard equity/futures/crypto/FX risk sizing capped by cash/available margin
     * - Full lot-size rounding down for F&O / MCX
     * - **Option underlying-futures SL translation** (`|underlyingEntry - underlyingSL| × |delta|`)
     */
    fun calculateShinyRockSize(input: ShinyRockSizingInput): ShinyRockSizingResult {
        val safeCapital = input.capital.max(BigDecimal.ZERO)
        val safeRiskPct = input.riskPercent.coerceIn(0.1, 5.0)
        val maxRisk = safeCapital
            .multiply(BigDecimal.valueOf(safeRiskPct / 100.0))
            .setScale(2, RoundingMode.HALF_UP)
        val safeLot = input.lotSize.coerceAtLeast(1)
        val entry = input.entryPrice.max(BigDecimal.ZERO)

        val useOptionTranslation = input.isOption &&
            input.underlyingEntry != null &&
            input.underlyingStopLoss != null &&
            input.underlyingEntry > 0.0 &&
            input.underlyingStopLoss > 0.0

        val translatedMove: Double?
        val riskPerUnitDouble: Double
        if (useOptionTranslation) {
            val underlyingRisk = abs(input.underlyingEntry!! - input.underlyingStopLoss!!)
            val delta = abs(input.optionDelta).coerceIn(0.10, 1.0)
            translatedMove = underlyingRisk * delta
            riskPerUnitDouble = translatedMove
        } else {
            translatedMove = null
            riskPerUnitDouble = abs(entry.toDouble() - input.stopLossPrice.toDouble())
        }

        if (safeCapital <= BigDecimal.ZERO || entry <= BigDecimal.ZERO || riskPerUnitDouble <= 1e-6) {
            return ShinyRockSizingResult(
                maxRiskAmount = maxRisk,
                riskPerUnit = BigDecimal.ZERO,
                rawUnitsByRisk = 0,
                unitsCappedByCapital = 0,
                recommendedQty = 0,
                recommendedLots = 0,
                estimatedNotional = BigDecimal.ZERO,
                actualRiskAmount = BigDecimal.ZERO,
                actualRiskPercent = 0.0,
                wasCappedByCapital = false,
                isOptionTranslated = useOptionTranslation,
                optionTranslatedSlMove = translatedMove,
                explanation = "Enter valid capital, entry, and Safety Stick stop-loss distance."
            )
        }

        val riskPerUnit = BigDecimal.valueOf(riskPerUnitDouble).setScale(2, RoundingMode.HALF_UP)
        val rawByRisk = floor(maxRisk.toDouble() / riskPerUnitDouble).toInt().coerceAtLeast(0)
        val buyingPower = (input.availableMargin ?: safeCapital).max(BigDecimal.ZERO)
        val capByCash = floor(buyingPower.toDouble() / entry.toDouble()).toInt().coerceAtLeast(0)
        val wasCapped = capByCash < rawByRisk
        val preLotQty = min(rawByRisk, capByCash)
        val lots = preLotQty / safeLot
        val recommendedQty = if (safeLot > 1) lots * safeLot else preLotQty

        val notional = entry.multiply(BigDecimal.valueOf(recommendedQty.toLong())).setScale(2, RoundingMode.HALF_UP)
        val actualRisk = BigDecimal.valueOf(riskPerUnitDouble * recommendedQty).setScale(2, RoundingMode.HALF_UP)
        val actualRiskPct = if (safeCapital > BigDecimal.ZERO) {
            (actualRisk.toDouble() / safeCapital.toDouble()) * 100.0
        } else 0.0

        val explanation = buildString {
            if (useOptionTranslation) {
                append("Option SL translated from underlying move × Δ${"%.2f".format(abs(input.optionDelta))}. ")
            }
            if (recommendedQty == 0) {
                append("1 lot (${safeLot} qty) exceeds your ${"%.1f".format(safeRiskPct)}% rock risk or cash limit.")
            } else {
                append("$rawByRisk qty by ${"%.1f".format(safeRiskPct)}% risk")
                if (wasCapped) append(" -> capped to $capByCash by cash/margin")
                if (safeLot > 1) append(" -> $lots lot(s) ($recommendedQty qty)")
                append(".")
            }
        }

        return ShinyRockSizingResult(
            maxRiskAmount = maxRisk,
            riskPerUnit = riskPerUnit,
            rawUnitsByRisk = rawByRisk,
            unitsCappedByCapital = capByCash,
            recommendedQty = recommendedQty,
            recommendedLots = if (safeLot > 1) lots else recommendedQty,
            estimatedNotional = notional,
            actualRiskAmount = actualRisk,
            actualRiskPercent = actualRiskPct,
            wasCappedByCapital = wasCapped,
            isOptionTranslated = useOptionTranslation,
            optionTranslatedSlMove = translatedMove,
            explanation = explanation
        )
    }

    /** Computes realized R-multiple (`netPnl / plannedRiskAmount`). */
    fun computeRMultiple(netPnl: Double, plannedRiskAmount: Double?): Double? {
        if (plannedRiskAmount == null || plannedRiskAmount <= 0.0 || !netPnl.isFinite()) return null
        return netPnl / plannedRiskAmount
    }

    /** Evaluates the **2% Daily Loss Lock** + mental state readiness for the Daily Tribe Check. */
    fun evaluateDailyLossLock(
        dateIst: String,
        todayNetPnl: Double,
        capital: Double,
        tribeCheck: DailyTribeCheck?
    ): DailyLossLockStatus {
        val safeCapital = max(0.0, capital)
        val maxPct = (tribeCheck?.maxDailyLossPct ?: 2.0).coerceIn(0.5, 10.0)
        val limit = safeCapital * (maxPct / 100.0)
        val lossSoFar = if (todayNetPnl < 0.0) abs(todayNetPnl) else 0.0
        val lossUsedPct = if (limit > 0.0) (lossSoFar / limit) * 100.0 else 0.0
        val locked = limit > 0.0 && lossSoFar >= limit
        val mentalOk = tribeCheck?.isMentalReady ?: true
        val newsFlag = tribeCheck?.hasDangerNews ?: false

        val headline = when {
            locked -> "DAILY LOSS LOCKED — close charts & protect the tribe"
            !mentalOk -> "Mental state ${tribeCheck?.mentalStateScore ?: 0}/10 (< 7) — sit on hands today"
            newsFlag -> "Danger weather active — stay flat around major news"
            else -> "Clear to hunt · ${"%.0f".format((100.0 - lossUsedPct).coerceAtLeast(0.0))}% daily rock budget left"
        }

        return DailyLossLockStatus(
            dateIst = dateIst,
            maxLossLimitAmount = limit,
            todayNetPnl = todayNetPnl,
            lossUsedPct = lossUsedPct.coerceIn(0.0, 200.0),
            isLocked = locked,
            mentalScoreOk = mentalOk,
            hasDangerNews = newsFlag,
            headline = headline
        )
    }

    private fun computeSessionVwap(candles: List<Candle>): Double? {
        if (candles.isEmpty()) return null
        var pvSum = 0.0
        var volSum = 0.0
        for (c in candles) {
            if (c.volume <= 0.0) continue
            val tp = (c.high + c.low + c.close) / 3.0
            pvSum += tp * c.volume
            volSum += c.volume
        }
        return if (volSum > 0.0) pvSum / volSum else null
    }

    private fun emaLast(values: List<Double>, period: Int): Double {
        if (values.isEmpty()) return 0.0
        val p = period.coerceAtLeast(1)
        val k = 2.0 / (p + 1.0)
        var ema = values.first()
        for (i in 1 until values.size) {
            ema = values[i] * k + ema * (1.0 - k)
        }
        return ema
    }

    private fun fmtPrice(v: Double): String =
        if (v >= 100.0) "%.2f".format(v) else "%.4f".format(v)
}
