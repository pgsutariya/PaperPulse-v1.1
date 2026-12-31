package com.example.domain.screener

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val DISPLAY_DT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.ENGLISH)

/** Grouping for research investment horizons. */
enum class HorizonBucket(val label: String, val rangeLabel: String, val guidance: String) {
    TACTICAL(
        label = "Tactical",
        rangeLabel = "Scalp–Swing",
        guidance = "Tactical watch only (Scalp / Sniper / Intraday / Swing). Logs levels for manual review — never auto-arms signals, paper trades, or orders."
    ),
    SHORT_TERM(
        label = "Short-Term",
        rangeLabel = "7D–1M",
        guidance = "Short-term watch: fundamentals rarely re-rate in 7–30 days. Focus on catalysts, liquidity, and risk notes."
    ),
    MEDIUM_TERM(
        label = "Medium-Term",
        rangeLabel = "3M–9M",
        guidance = "Medium-term watch: track quarterly results, OPM trend, working capital, and promoter pledge changes."
    ),
    LONG_TERM(
        label = "Long-Term",
        rangeLabel = "1Y–10Y",
        guidance = "Long-term compounding: prioritize ROE, 3Y profit/sales CAGR, low D/E, cash conversion, and dividend consistency."
    )
}

/**
 * Investment & tactical research timeframes supported in Lion Stocks
 * (Scalp, Sniper, Intraday, Swing, 7D, 15D, 1M, 3M, 6M, 9M, 1Y–10Y).
 * Used strictly for read-only thesis tracking and horizon breakdowns — never for live orders or alerts.
 */
@Serializable
enum class InvestmentHorizon(
    val shortLabel: String,
    val fullLabel: String,
    val days: Long,
    val bucket: HorizonBucket
) {
    SCALP("Scalp", "Scalp", 1L, HorizonBucket.TACTICAL),
    SNIPER("Sniper", "Sniper", 1L, HorizonBucket.TACTICAL),
    INTRADAY("Intraday", "Intraday", 1L, HorizonBucket.TACTICAL),
    SWING("Swing", "Swing", 5L, HorizonBucket.TACTICAL),
    D7("7D", "7 Days", 7L, HorizonBucket.SHORT_TERM),
    D15("15D", "15 Days", 15L, HorizonBucket.SHORT_TERM),
    M1("1M", "1 Month", 30L, HorizonBucket.SHORT_TERM),
    M3("3M", "3 Months", 90L, HorizonBucket.MEDIUM_TERM),
    M6("6M", "6 Months", 180L, HorizonBucket.MEDIUM_TERM),
    M9("9M", "9 Months", 270L, HorizonBucket.MEDIUM_TERM),
    Y1("1Y", "1 Year", 365L, HorizonBucket.LONG_TERM),
    Y2("2Y", "2 Years", 730L, HorizonBucket.LONG_TERM),
    Y3("3Y", "3 Years", 1095L, HorizonBucket.LONG_TERM),
    Y4("4Y", "4 Years", 1460L, HorizonBucket.LONG_TERM),
    Y5("5Y", "5 Years", 1825L, HorizonBucket.LONG_TERM),
    Y6("6Y", "6 Years", 2190L, HorizonBucket.LONG_TERM),
    Y7("7Y", "7 Years", 2555L, HorizonBucket.LONG_TERM),
    Y8("8Y", "8 Years", 2920L, HorizonBucket.LONG_TERM),
    Y9("9Y", "9 Years", 3285L, HorizonBucket.LONG_TERM),
    Y10("10Y", "10 Years", 3650L, HorizonBucket.LONG_TERM);

    companion object {
        val DEFAULT: InvestmentHorizon = Y3

        fun fromStorageKey(raw: String?): InvestmentHorizon =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}

@Serializable
enum class LionResearchStatus {
    OPEN,
    CLOSED
}

/** Detailed lifecycle state mirroring Signal/Setup tracking semantics (read-only research). */
@Serializable
enum class LionTrackingStatus(val label: String, val isOpen: Boolean, val isTriggered: Boolean) {
    ARMED("Armed", isOpen = true, isTriggered = false),
    OPEN("Open · Live", isOpen = true, isTriggered = true),
    AT_T1("T1 Hit · Trail SL", isOpen = true, isTriggered = true),
    AT_T2("T2 Hit · Trail T1", isOpen = true, isTriggered = true),
    T3_HIT("T3 Hit", isOpen = false, isTriggered = true),
    SL_HIT("SL Hit", isOpen = false, isTriggered = true),
    EXPIRED("Expired", isOpen = false, isTriggered = false),
    CLOSED("Closed", isOpen = false, isTriggered = true)
}

@Serializable
enum class LionResearchOutcome(val label: String) {
    THESIS_MET("Thesis Met"),
    UNDERPERFORMED("Underperformed"),
    INVALIDATED("Invalidated"),
    NEUTRAL("Neutral")
}

/**
 * Strictly read-only research watch / journal entry stored in app-private JSON.
 * Never linked to paper trades, live orders, signal engines, or alerts.
 */
@Serializable
data class LionResearchEntry(
    val id: String,
    val symbol: String,
    val companyName: String,
    val capTierName: String,
    val amfiRank: Int? = null,
    val horizon: InvestmentHorizon,
    val entryDateIso: String,
    val targetDateIso: String,
    val entryPrice: Double? = null,
    val stopLoss: Double? = null,
    val initialStopLoss: Double? = null,
    val trailingStopLoss: Double? = null,
    val target1: Double? = null,
    val target2: Double? = null,
    val target3: Double? = null,
    val trailingTarget: Double? = null,
    val thesisNote: String = "",
    val status: LionResearchStatus = LionResearchStatus.OPEN,
    val trackingStatus: LionTrackingStatus = LionTrackingStatus.OPEN,
    val armedAtMillis: Long? = null,
    val triggeredAtMillis: Long? = null,
    val breakEvenAtMillis: Long? = null,
    val t1ReachedAtMillis: Long? = null,
    val t2ReachedAtMillis: Long? = null,
    val validTillMillis: Long? = null,
    val bestPrice: Double? = null,
    val worstPrice: Double? = null,
    val direction: Int = 1,
    val closedDateIso: String? = null,
    val exitPrice: Double? = null,
    val outcome: LionResearchOutcome? = null,
    val closingNote: String = ""
) {
    val capTier: CapTier
        get() = CapTier.entries.firstOrNull { it.name.equals(capTierName, ignoreCase = true) }
            ?: CapTier.fromAmfiRank(amfiRank)

    val hasPricePlan: Boolean
        get() = stopLoss != null || initialStopLoss != null || trailingStopLoss != null ||
            target1 != null || target2 != null || target3 != null || trailingTarget != null

    val effectiveInitialStop: Double?
        get() = initialStopLoss ?: stopLoss

    fun riskRewardRatio(target: Double?): Double? {
        val entry = entryPrice ?: return null
        val sl = effectiveInitialStop ?: return null
        val tgt = target ?: return null
        if (entry <= 0.0 || sl <= 0.0 || tgt <= 0.0) return null
        val risk = entry - sl
        val reward = tgt - entry
        if (risk <= 0.0 || reward <= 0.0) return null
        return reward / risk
    }

    /** Informational long-only cash equity hit status comparing [currentPrice] to SL / T1 / T2 / T3. */
    fun priceLevelHitLabel(currentPrice: Double?): String? {
        val curr = currentPrice ?: return null
        if (curr <= 0.0) return null
        val entry = entryPrice
        val t3 = target3
        val t2 = target2
        val t1 = target1
        val sl = trailingStopLoss ?: stopLoss ?: initialStopLoss
        if (t3 != null && t3 > 0.0 && (entry == null || t3 > entry) && curr >= t3) return "T3 Reached"
        if (t2 != null && t2 > 0.0 && (entry == null || t2 > entry) && curr >= t2) return "T2 Reached"
        if (t1 != null && t1 > 0.0 && (entry == null || t1 > entry) && curr >= t1) return "T1 Reached"
        if (sl != null && sl > 0.0 && (entry == null || sl < entry) && curr <= sl) return "SL Hit"
        return null
    }

    fun realizedReturnPct(): Double? {
        val entry = entryPrice ?: return null
        val exit = exitPrice ?: return null
        if (entry <= 0.0 || exit < 0.0) return null
        return ((exit - entry) / entry) * 100.0
    }

    fun unrealizedReturnPct(currentPrice: Double?): Double? {
        val entry = entryPrice ?: return null
        val curr = currentPrice ?: return null
        if (entry <= 0.0 || curr < 0.0) return null
        return ((curr - entry) / entry) * 100.0
    }

    fun daysRemaining(today: LocalDate = LocalDate.now()): Long? {
        val target = runCatching { LocalDate.parse(targetDateIso) }.getOrNull() ?: return null
        return ChronoUnit.DAYS.between(today, target)
    }

    fun daysElapsed(today: LocalDate = LocalDate.now()): Long? {
        val start = runCatching { LocalDate.parse(entryDateIso) }.getOrNull() ?: return null
        return ChronoUnit.DAYS.between(start, today).coerceAtLeast(0L)
    }
}

/** Evaluated read-only tracking snapshot matching SignalStopManager / PatternTrackedSetupCard semantics. */
data class LionLiveTrackingSnapshot(
    val status: LionTrackingStatus,
    val statusBadge: String,
    val effectiveStop: Double?,
    val initialStop: Double?,
    val stopLabel: String,
    val activeTarget: Double?,
    val targetLabel: String,
    val isStopAtCostOrBetter: Boolean,
    val isTrailingLive: Boolean,
    val isExpired: Boolean,
    val bestPrice: Double?,
    val worstPrice: Double?,
    val mfeR: Double?,
    val maeR: Double?,
    val resultR: Double?,
    val validTillText: String,
    val timingLine: String
)

object LionTrackingEvaluator {

    fun formatIstMillis(millis: Long?): String? {
        if (millis == null || millis <= 0L) return null
        return runCatching {
            Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(DISPLAY_DT) + " IST"
        }.getOrNull()
    }

    fun defaultValidTillMillis(targetDateIso: String): Long? = runCatching {
        LocalDate.parse(targetDateIso).atTime(15, 30).atZone(IST_ZONE).toInstant().toEpochMilli()
    }.getOrNull()

    /**
     * Evaluates monotonic trailing SL, trailing target, trigger/armed/open/closed state,
     * R-multiples (strictly against initial stop), and valid-till timing for a [LionResearchEntry].
     * Pure & read-only — never mutates orders, paper trades, or signal engine state.
     */
    fun evaluate(
        entry: LionResearchEntry,
        currentPrice: Double?,
        nowMillis: Long = System.currentTimeMillis()
    ): LionLiveTrackingSnapshot {
        val entryPx = entry.entryPrice?.takeIf { it > 0.0 }
        val initSl = entry.effectiveInitialStop?.takeIf { it > 0.0 }
        val baseStop = (entry.trailingStopLoss ?: entry.stopLoss ?: initSl)?.takeIf { it > 0.0 }
        val t1 = entry.target1?.takeIf { it > 0.0 }
        val t2 = entry.target2?.takeIf { it > 0.0 }
        val t3 = entry.target3?.takeIf { it > 0.0 }
        val curr = currentPrice?.takeIf { it > 0.0 }
        val validTillMs = entry.validTillMillis ?: defaultValidTillMillis(entry.targetDateIso)
        val isClosedRecord = entry.status == LionResearchStatus.CLOSED

        var effectiveStop = baseStop
        var status = when {
            isClosedRecord -> entry.trackingStatus.takeIf { !it.isOpen } ?: LionTrackingStatus.CLOSED
            else -> entry.trackingStatus
        }
        val expiredNow = !isClosedRecord && !status.isTriggered && validTillMs != null && nowMillis > validTillMs

        val evalBest = listOfNotNull(entry.bestPrice, if (isClosedRecord) entry.exitPrice else curr).maxOrNull()
        val evalWorst = listOfNotNull(entry.worstPrice, if (isClosedRecord) entry.exitPrice else curr).minOrNull()

        val hasLongGeometry = entryPx != null && initSl != null && entryPx > initSl
        val risk = if (hasLongGeometry) (entryPx!! - initSl!!) else null

        if (!isClosedRecord && status.isTriggered && entryPx != null && curr != null) {
            val peak = evalBest ?: curr
            val reachedT3 = t3 != null && t3 > entryPx && peak >= t3
            val reachedT2 = t2 != null && t2 > entryPx && peak >= t2
            val reachedT1 = t1 != null && t1 > entryPx && peak >= t1
            val reachedBe = t1 != null && t1 > entryPx && peak >= (entryPx + 0.5 * (t1 - entryPx))

            if (reachedT2 && t1 != null) {
                if (effectiveStop == null || t1 > effectiveStop) effectiveStop = t1
                status = LionTrackingStatus.AT_T2
            } else if (reachedT1) {
                if (effectiveStop == null || entryPx > effectiveStop) effectiveStop = entryPx
                status = LionTrackingStatus.AT_T1
            } else if (reachedBe) {
                if (effectiveStop == null || entryPx > effectiveStop) effectiveStop = entryPx
            }

            if (reachedT3) {
                status = LionTrackingStatus.T3_HIT
            } else if (effectiveStop != null && curr <= effectiveStop && status != LionTrackingStatus.AT_T2) {
                status = LionTrackingStatus.SL_HIT
            }
        } else if (expiredNow) {
            status = LionTrackingStatus.EXPIRED
        }

        val isStopAtCost = entryPx != null && effectiveStop != null && effectiveStop >= entryPx - 1e-6
        val isTrailingLive = status == LionTrackingStatus.AT_T1 ||
            status == LionTrackingStatus.AT_T2 ||
            (entry.trailingStopLoss != null && initSl != null && entry.trailingStopLoss > initSl + 1e-6)

        val stopLabel = when {
            status == LionTrackingStatus.AT_T2 && t1 != null && effectiveStop != null && effectiveStop >= t1 - 1e-6 -> "Trail SL (T1)"
            isTrailingLive && isStopAtCost -> "Trail SL (Cost)"
            isTrailingLive -> "Trail SL"
            isStopAtCost -> "SL (Cost)"
            else -> "Stop"
        }

        val (activeTarget, targetLabel) = when {
            entry.trailingTarget != null && entry.trailingTarget > 0.0 -> entry.trailingTarget to "Trail Target"
            status == LionTrackingStatus.AT_T2 -> (t3 ?: t2 ?: t1) to if (t3 != null) "Trail T3" else "Target"
            status == LionTrackingStatus.AT_T1 -> (t2 ?: t3 ?: t1) to if (t2 != null) "Trail T2" else "Target"
            else -> (t1 ?: t2 ?: t3) to if (t1 != null) "Target 1" else "Target"
        }

        val mfeR = if (risk != null && risk > 0.0 && entryPx != null && evalBest != null) {
            (evalBest - entryPx) / risk
        } else null
        val maeR = if (risk != null && risk > 0.0 && entryPx != null && evalWorst != null) {
            (evalWorst - entryPx) / risk
        } else null
        val resultR = if (isClosedRecord && risk != null && risk > 0.0 && entryPx != null && entry.exitPrice != null) {
            (entry.exitPrice - entryPx) / risk
        } else null

        val validLabel = formatIstMillis(validTillMs)
            ?: runCatching { ScreenerFormatters.formatDate(LocalDate.parse(entry.targetDateIso)) }.getOrDefault(entry.targetDateIso)
        val validTillText = when {
            isClosedRecord -> "Closed ${runCatching { ScreenerFormatters.formatDate(LocalDate.parse(entry.closedDateIso)) }.getOrDefault(entry.closedDateIso.orEmpty())}"
            expiredNow -> "Expired $validLabel"
            else -> "Valid till $validLabel"
        }

        val armedTxt = formatIstMillis(entry.armedAtMillis)
            ?: runCatching { ScreenerFormatters.formatDate(LocalDate.parse(entry.entryDateIso)) }.getOrDefault(entry.entryDateIso)
        val trigTxt = formatIstMillis(entry.triggeredAtMillis)
        val timingLine = buildString {
            append("Armed $armedTxt")
            if (trigTxt != null) append(" · Triggered $trigTxt")
            if (isClosedRecord && !entry.closedDateIso.isNullOrBlank()) {
                val closedTxt = runCatching {
                    ScreenerFormatters.formatDate(LocalDate.parse(entry.closedDateIso))
                }.getOrDefault(entry.closedDateIso)
                append(" · Closed $closedTxt")
            } else {
                append(" · $validTillText")
            }
        }

        val badge = when {
            isClosedRecord && entry.outcome != null -> entry.outcome.label
            else -> status.label
        }

        return LionLiveTrackingSnapshot(
            status = status,
            statusBadge = badge,
            effectiveStop = effectiveStop,
            initialStop = initSl,
            stopLabel = stopLabel,
            activeTarget = activeTarget,
            targetLabel = targetLabel,
            isStopAtCostOrBetter = isStopAtCost,
            isTrailingLive = isTrailingLive,
            isExpired = expiredNow,
            bestPrice = evalBest,
            worstPrice = evalWorst,
            mfeR = mfeR,
            maeR = maeR,
            resultR = resultR,
            validTillText = validTillText,
            timingLine = timingLine
        )
    }
}

data class LionPerformanceBreakdownRow(
    val key: String,
    val label: String,
    val closedCount: Int,
    val positiveCount: Int,
    val negativeCount: Int,
    val pricedCount: Int,
    val avgReturnPct: Double?,
    val hitRatePct: Double?
)

data class LionPerformanceSummary(
    val totalClosed: Int = 0,
    val pricedCount: Int = 0,
    val positiveCount: Int = 0,
    val negativeCount: Int = 0,
    val flatCount: Int = 0,
    val hitRatePct: Double? = null,
    val avgReturnPct: Double? = null,
    val bestReturnPct: Double? = null,
    val worstReturnPct: Double? = null,
    val thesisMetCount: Int = 0,
    val invalidatedCount: Int = 0,
    val byCapTier: List<LionPerformanceBreakdownRow> = emptyList(),
    val byHorizon: List<LionPerformanceBreakdownRow> = emptyList()
)

object LionResearchPerformanceCalculator {

    /**
     * Computes honest performance statistics strictly from closed [LionResearchEntry] records.
     * Missing prices are never treated as 0% — they are excluded from return averages and reported honestly.
     */
    fun compute(closedEntries: List<LionResearchEntry>): LionPerformanceSummary {
        val closed = closedEntries.filter { it.status == LionResearchStatus.CLOSED }
        if (closed.isEmpty()) return LionPerformanceSummary()

        val pricedReturns = closed.mapNotNull { it.realizedReturnPct() }
        val positiveCount = pricedReturns.count { it > 0.001 }
        val negativeCount = pricedReturns.count { it < -0.001 }
        val flatCount = pricedReturns.size - positiveCount - negativeCount
        val thesisMet = closed.count { it.outcome == LionResearchOutcome.THESIS_MET }
        val invalidated = closed.count { it.outcome == LionResearchOutcome.INVALIDATED }

        val decidedOutcomes = closed.count {
            it.outcome == LionResearchOutcome.THESIS_MET ||
                it.outcome == LionResearchOutcome.UNDERPERFORMED ||
                it.outcome == LionResearchOutcome.INVALIDATED
        }
        val hitRate = when {
            pricedReturns.isNotEmpty() -> (positiveCount.toDouble() / pricedReturns.size) * 100.0
            decidedOutcomes > 0 -> (thesisMet.toDouble() / decidedOutcomes) * 100.0
            else -> null
        }

        val byTier = CapTier.entries.mapNotNull { tier ->
            val group = closed.filter { it.capTier == tier }
            if (group.isEmpty()) null else buildBreakdown(tier.name, tier.label, group)
        }

        val byHorizon = InvestmentHorizon.entries.mapNotNull { h ->
            val group = closed.filter { it.horizon == h }
            if (group.isEmpty()) null else buildBreakdown(h.name, h.fullLabel, group)
        }

        return LionPerformanceSummary(
            totalClosed = closed.size,
            pricedCount = pricedReturns.size,
            positiveCount = positiveCount,
            negativeCount = negativeCount,
            flatCount = flatCount,
            hitRatePct = hitRate,
            avgReturnPct = if (pricedReturns.isNotEmpty()) pricedReturns.average() else null,
            bestReturnPct = pricedReturns.maxOrNull(),
            worstReturnPct = pricedReturns.minOrNull(),
            thesisMetCount = thesisMet,
            invalidatedCount = invalidated,
            byCapTier = byTier,
            byHorizon = byHorizon
        )
    }

    private fun buildBreakdown(
        key: String,
        label: String,
        group: List<LionResearchEntry>
    ): LionPerformanceBreakdownRow {
        val returns = group.mapNotNull { it.realizedReturnPct() }
        val pos = returns.count { it > 0.001 }
        val neg = returns.count { it < -0.001 }
        val hit = if (returns.isNotEmpty()) {
            (pos.toDouble() / returns.size) * 100.0
        } else {
            val decided = group.count {
                it.outcome == LionResearchOutcome.THESIS_MET ||
                    it.outcome == LionResearchOutcome.UNDERPERFORMED ||
                    it.outcome == LionResearchOutcome.INVALIDATED
            }
            if (decided > 0) {
                (group.count { it.outcome == LionResearchOutcome.THESIS_MET }.toDouble() / decided) * 100.0
            } else {
                null
            }
        }
        return LionPerformanceBreakdownRow(
            key = key,
            label = label,
            closedCount = group.size,
            positiveCount = pos,
            negativeCount = neg,
            pricedCount = returns.size,
            avgReturnPct = if (returns.isNotEmpty()) returns.average() else null,
            hitRatePct = hit
        )
    }
}
