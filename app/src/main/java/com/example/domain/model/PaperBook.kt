package com.example.domain.model

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.time.LocalTime
import java.util.Locale

enum class PaperBook(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    MAIN(
        id = "MAIN",
        label = "Main Desk",
        shortLabel = "Main",
        description = "Primary diversified paper trading desk"
    ),
    SCALPING(
        id = "SCALPING",
        label = "Scalping",
        shortLabel = "Scalp",
        description = "High-tempo intraday options & momentum scalps"
    ),
    SWING(
        id = "SWING",
        label = "Swing Book",
        shortLabel = "Swing",
        description = "Multi-session carry-forward setups"
    ),
    CHALLENGE(
        id = "CHALLENGE",
        label = "Challenge",
        shortLabel = "Challenge",
        description = "Prop-style evaluation book with profit & drawdown limits"
    );

    companion object {
        fun fromId(raw: String?): PaperBook {
            val clean = raw?.trim() ?: return MAIN
            return entries.firstOrNull { it.id.equals(clean, ignoreCase = true) } ?: MAIN
        }
    }
}

@Serializable
data class ChallengeBookConfig(
    val targetProfitPercent: Double = 8.0,
    val maxDrawdownPercent: Double = 4.0,
    val startingCapitalInr: Double = 500_000.0,
    val startingCapitalUsd: Double = 5_000.0
) {
    fun sanitized(): ChallengeBookConfig = copy(
        targetProfitPercent = targetProfitPercent.coerceIn(2.0, 50.0),
        maxDrawdownPercent = maxDrawdownPercent.coerceIn(1.0, 25.0),
        startingCapitalInr = startingCapitalInr.coerceIn(25_000.0, 10_000_000.0),
        startingCapitalUsd = startingCapitalUsd.coerceIn(500.0, 500_000.0)
    )

    companion object {
        val DEFAULT = ChallengeBookConfig()
    }
}

data class ChallengeBookProgress(
    val config: ChallengeBookConfig = ChallengeBookConfig.DEFAULT,
    val realisedPnlInr: BigDecimal = BigDecimal.ZERO,
    val unrealisedPnlInr: BigDecimal = BigDecimal.ZERO,
    val totalReturnPercent: Double = 0.0,
    val maxDrawdownPercent: Double = 0.0,
    val targetProgressRatio: Float = 0f,
    val drawdownUsedRatio: Float = 0f,
    val tradeCount: Int = 0,
    val winRatePercent: Int = 0,
    val statusLabel: String = "IN PROGRESS",
    val passed: Boolean = false,
    val breached: Boolean = false
)

object ChallengeBookEvaluator {
    fun evaluate(
        config: ChallengeBookConfig,
        challengeEntries: List<TradeJournalEntry>,
        openChallengeUnrealisedInr: BigDecimal,
        openChallengeUnrealisedUsd: BigDecimal
    ): ChallengeBookProgress {
        val clean = config.sanitized()
        val inrRealised = challengeEntries
            .filter { !it.segment.isUsdDenominated }
            .fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) }
        val usdRealised = challengeEntries
            .filter { it.segment.isUsdDenominated }
            .fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) }

        // Combine INR book return % and USD book return % cleanly using each sub-book's capital
        val inrTrades = challengeEntries.count { !it.segment.isUsdDenominated }
        val usdTrades = challengeEntries.count { it.segment.isUsdDenominated }
        val inrTotal = inrRealised.add(openChallengeUnrealisedInr)
        val usdTotal = usdRealised.add(openChallengeUnrealisedUsd)

        val useUsdAsPrimary = inrTrades == 0 && openChallengeUnrealisedInr == BigDecimal.ZERO &&
            (usdTrades > 0 || openChallengeUnrealisedUsd != BigDecimal.ZERO)

        val primaryCapital = if (useUsdAsPrimary) clean.startingCapitalUsd else clean.startingCapitalInr
        val primaryTotalPnl = if (useUsdAsPrimary) usdTotal.toDouble() else inrTotal.toDouble()
        val returnPct = if (primaryCapital > 0.0) (primaryTotalPnl / primaryCapital) * 100.0 else 0.0

        val scopedForCurve = challengeEntries
            .filter { it.segment.isUsdDenominated == useUsdAsPrimary }
            .sortedBy { it.closedAtMillis }

        var equity = primaryCapital
        var peak = primaryCapital
        var maxDdPct = 0.0
        for (entry in scopedForCurve) {
            equity += entry.netPnl.toDouble()
            if (equity > peak) peak = equity
            if (peak > 0.0) {
                val dd = ((peak - equity) / peak) * 100.0
                if (dd > maxDdPct) maxDdPct = dd
            }
        }
        val liveEquity = primaryCapital + primaryTotalPnl
        if (liveEquity > peak) peak = liveEquity
        if (peak > 0.0) {
            val liveDd = ((peak - liveEquity) / peak) * 100.0
            if (liveDd > maxDdPct) maxDdPct = liveDd
        }

        val breached = maxDdPct >= clean.maxDrawdownPercent
        val passed = !breached && returnPct >= clean.targetProfitPercent
        val statusLabel = when {
            breached -> "MAX DD BREACHED"
            passed -> "TARGET PASSED"
            challengeEntries.isEmpty() && openChallengeUnrealisedInr == BigDecimal.ZERO && openChallengeUnrealisedUsd == BigDecimal.ZERO -> "READY"
            else -> "ACTIVE"
        }

        val wins = challengeEntries.count { it.netPnl > BigDecimal.ZERO }
        val winRate = if (challengeEntries.isEmpty()) 0 else (wins * 100) / challengeEntries.size

        return ChallengeBookProgress(
            config = clean,
            realisedPnlInr = inrRealised,
            unrealisedPnlInr = openChallengeUnrealisedInr,
            totalReturnPercent = returnPct,
            maxDrawdownPercent = maxDdPct,
            targetProgressRatio = (returnPct / clean.targetProfitPercent).toFloat().coerceIn(0f, 1f),
            drawdownUsedRatio = (maxDdPct / clean.maxDrawdownPercent).toFloat().coerceIn(0f, 1f),
            tradeCount = challengeEntries.size,
            winRatePercent = winRate,
            statusLabel = statusLabel,
            passed = passed,
            breached = breached
        )
    }
}

@Serializable
data class CustomSquareOffConfig(
    val enabled: Boolean = false,
    val indiaEqHourIst: Int = 15,
    val indiaEqMinuteIst: Int = 15,
    val indiaOptionsHourIst: Int = 15,
    val indiaOptionsMinuteIst: Int = 40
) {
    fun sanitized(): CustomSquareOffConfig = copy(
        indiaEqHourIst = indiaEqHourIst.coerceIn(9, 15),
        indiaEqMinuteIst = indiaEqMinuteIst.coerceIn(0, 59),
        indiaOptionsHourIst = indiaOptionsHourIst.coerceIn(9, 15),
        indiaOptionsMinuteIst = indiaOptionsMinuteIst.coerceIn(0, 59)
    ).let { cfg ->
        // Keep within exchange trading envelope so square-off is valid (09:20..15:30 Eq, 09:20..15:45 Opt)
        val eqTime = cfg.toIndiaEqLocalTime()
        val optTime = cfg.toIndiaOptionsLocalTime()
        val safeEq = if (eqTime < LocalTime.of(9, 20)) LocalTime.of(9, 20)
        else if (eqTime > LocalTime.of(15, 29)) LocalTime.of(15, 29)
        else eqTime
        val safeOpt = if (optTime < LocalTime.of(9, 20)) LocalTime.of(9, 20)
        else if (optTime > LocalTime.of(15, 44)) LocalTime.of(15, 44)
        else optTime
        cfg.copy(
            indiaEqHourIst = safeEq.hour,
            indiaEqMinuteIst = safeEq.minute,
            indiaOptionsHourIst = safeOpt.hour,
            indiaOptionsMinuteIst = safeOpt.minute
        )
    }

    fun toIndiaEqLocalTime(): LocalTime = LocalTime.of(
        indiaEqHourIst.coerceIn(9, 15),
        indiaEqMinuteIst.coerceIn(0, 59)
    )

    fun toIndiaOptionsLocalTime(): LocalTime = LocalTime.of(
        indiaOptionsHourIst.coerceIn(9, 15),
        indiaOptionsMinuteIst.coerceIn(0, 59)
    )

    fun formatEqLabel(): String = String.format(Locale.US, "%02d:%02d IST", indiaEqHourIst, indiaEqMinuteIst)
    fun formatOptLabel(): String = String.format(Locale.US, "%02d:%02d IST (Options)", indiaOptionsHourIst, indiaOptionsMinuteIst)

    companion object {
        val DEFAULT = CustomSquareOffConfig()
    }
}
