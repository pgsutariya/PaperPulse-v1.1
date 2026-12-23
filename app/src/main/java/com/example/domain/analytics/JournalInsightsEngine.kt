package com.example.domain.analytics

import com.example.domain.engine.MarketClock
import com.example.domain.model.ExitReason
import com.example.domain.model.TradeJournalEntry
import com.example.domain.strategy.MicroSlTrade
import com.example.domain.strategy.MicroSlTradeStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

enum class TradeMistakeTag(val label: String, val penaltyPoints: Int) {
    MISSING_NOTES("Missing Notes", 2),
    RAPID_REENTRY("Rapid Re-Entry (<5m)", 6),
    OVERSIZED_LOSS("Oversized Loss (>2R)", 8),
    EARLY_EXIT("Early Tiny Win (<0.4R)", 3),
    HIGH_FEE_DRAG("High Fee Drag", 4),
    MANUAL_STOP("Manual Loss Exit", 3)
}

data class RMultipleStats(
    val rUnit: Double = 0.0,
    val avgR: Double = 0.0,
    val bestR: Double = 0.0,
    val worstR: Double = 0.0,
    val expectancyR: Double = 0.0,
    val tradeCount: Int = 0
)

data class JournalDisciplineSummary(
    val score: Int = 100,
    val grade: String = "A+",
    val mistakeCounts: Map<TradeMistakeTag, Int> = emptyMap(),
    val taggedTradeCount: Int = 0,
    val totalTrades: Int = 0
)

data class EngineComparisonSide(
    val label: String,
    val closedTrades: Int,
    val winRatePercent: Double,
    val netPnlInr: Double,
    val avgR: Double,
    val maxDrawdownInr: Double
)

data class MicroSlVsTiersComparison(
    val microSl: EngineComparisonSide,
    val tiersJournal: EngineComparisonSide
)

/**
 * Pure Kotlin analytics engine computing R-multiples, auto-tagged execution mistakes,
 * a 0–100 Discipline Score, Micro SL vs Tiers side-by-side comparison, and CSV/JSON exports.
 */
object JournalInsightsEngine {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun computeRMultiples(entries: List<TradeJournalEntry>): RMultipleStats {
        if (entries.isEmpty()) return RMultipleStats()
        val lossesAbs = entries
            .filter { it.netPnl < BigDecimal.ZERO }
            .map { it.netPnl.abs().toDouble() }
            .sorted()
        val rUnit = when {
            lossesAbs.isNotEmpty() -> {
                val mid = lossesAbs.size / 2
                if (lossesAbs.size % 2 == 1) lossesAbs[mid] else (lossesAbs[mid - 1] + lossesAbs[mid]) / 2.0
            }
            else -> entries.map { it.netPnl.abs().toDouble() }.average().takeIf { it > 0.0 } ?: 1.0
        }.coerceAtLeast(1.0)

        val rValues = entries.map { (it.netPnl.toDouble() / rUnit).coerceIn(-10.0, 20.0) }
        val avgR = rValues.average()
        val wins = rValues.filter { it > 0.0 }
        val losses = rValues.filter { it < 0.0 }
        val winProb = wins.size.toDouble() / rValues.size.toDouble()
        val lossProb = losses.size.toDouble() / rValues.size.toDouble()
        val avgWinR = if (wins.isEmpty()) 0.0 else wins.average()
        val avgLossAbsR = if (losses.isEmpty()) 0.0 else losses.map { abs(it) }.average()
        val expectancy = (winProb * avgWinR) - (lossProb * avgLossAbsR)

        return RMultipleStats(
            rUnit = rUnit,
            avgR = avgR,
            bestR = rValues.maxOrNull() ?: 0.0,
            worstR = rValues.minOrNull() ?: 0.0,
            expectancyR = expectancy,
            tradeCount = entries.size
        )
    }

    fun evaluateDiscipline(
        entries: List<TradeJournalEntry>,
        rUnit: Double
    ): JournalDisciplineSummary {
        if (entries.isEmpty()) return JournalDisciplineSummary()
        val safeR = rUnit.coerceAtLeast(1.0)
        val sorted = entries.sortedBy { it.closedAtMillis }
        val counts = LinkedHashMap<TradeMistakeTag, Int>()
        var penaltyTotal = 0
        var taggedTrades = 0

        sorted.forEachIndexed { idx, entry ->
            val tradeMistakes = mutableSetOf<TradeMistakeTag>()
            val net = entry.netPnl.toDouble()
            val gross = entry.grossPnl.toDouble()
            val fees = entry.charges.toDouble()
            val r = net / safeR

            if (entry.notes.isBlank() && entry.tags.isEmpty()) {
                tradeMistakes.add(TradeMistakeTag.MISSING_NOTES)
            }
            if (idx > 0) {
                val prev = sorted[idx - 1]
                val gapMs = entry.openedAtMillis - prev.closedAtMillis
                if (prev.netPnl < BigDecimal.ZERO && gapMs in 0L..(5 * 60_000L)) {
                    tradeMistakes.add(TradeMistakeTag.RAPID_REENTRY)
                }
            }
            if (r < -2.0) {
                tradeMistakes.add(TradeMistakeTag.OVERSIZED_LOSS)
            }
            if (net > 0.0 && r < 0.4 && entry.exitReason == ExitReason.MANUAL_EXIT) {
                tradeMistakes.add(TradeMistakeTag.EARLY_EXIT)
            }
            if (fees > 0.0 && abs(gross) > 0.0 && (fees / abs(gross)) >= 0.30) {
                tradeMistakes.add(TradeMistakeTag.HIGH_FEE_DRAG)
            }
            if (net < 0.0 && entry.exitReason == ExitReason.MANUAL_EXIT) {
                tradeMistakes.add(TradeMistakeTag.MANUAL_STOP)
            }

            if (tradeMistakes.isNotEmpty()) {
                taggedTrades++
                tradeMistakes.forEach { tag ->
                    counts[tag] = (counts[tag] ?: 0) + 1
                    penaltyTotal += tag.penaltyPoints
                }
            }
        }

        val normalizedPenalty = (penaltyTotal.toDouble() / sorted.size.toDouble()) * 3.5
        val score = (100.0 - normalizedPenalty).toInt().coerceIn(0, 100)
        val grade = when {
            score >= 90 -> "A+"
            score >= 80 -> "A"
            score >= 70 -> "B"
            score >= 55 -> "C"
            else -> "D"
        }

        return JournalDisciplineSummary(
            score = score,
            grade = grade,
            mistakeCounts = counts.entries.sortedByDescending { it.value }.associate { it.key to it.value },
            taggedTradeCount = taggedTrades,
            totalTrades = sorted.size
        )
    }

    fun compareMicroSlVsTiers(
        microSlTrades: List<MicroSlTrade>,
        indiaJournalEntries: List<TradeJournalEntry>,
        tiersRStats: RMultipleStats
    ): MicroSlVsTiersComparison {
        val closedMicro = microSlTrades.filter { it.status == MicroSlTradeStatus.CLOSED }
        val microWins = closedMicro.count { it.netInr > 0.0 }
        val microWinRate = if (closedMicro.isEmpty()) 0.0 else (microWins * 100.0) / closedMicro.size
        val microNet = closedMicro.sumOf { it.netInr }
        val microAvgR = if (closedMicro.isEmpty()) 0.0 else closedMicro.map { it.netR }.average()
        var mEq = 0.0
        var mPeak = 0.0
        var mMaxDd = 0.0
        closedMicro.sortedBy { "${it.date}_${it.exitTime}" }.forEach { t ->
            mEq += t.netInr
            if (mEq > mPeak) mPeak = mEq
            val dd = mPeak - mEq
            if (dd > mMaxDd) mMaxDd = dd
        }

        val tiersWins = indiaJournalEntries.count { it.netPnl > BigDecimal.ZERO }
        val tiersWinRate = if (indiaJournalEntries.isEmpty()) 0.0 else (tiersWins * 100.0) / indiaJournalEntries.size
        val tiersNet = indiaJournalEntries.sumOf { it.netPnl.toDouble() }
        var tEq = 0.0
        var tPeak = 0.0
        var tMaxDd = 0.0
        indiaJournalEntries.sortedBy { it.closedAtMillis }.forEach { e ->
            tEq += e.netPnl.toDouble()
            if (tEq > tPeak) tPeak = tEq
            val dd = tPeak - tEq
            if (dd > tMaxDd) tMaxDd = dd
        }

        return MicroSlVsTiersComparison(
            microSl = EngineComparisonSide(
                label = "Micro SL",
                closedTrades = closedMicro.size,
                winRatePercent = microWinRate,
                netPnlInr = microNet,
                avgR = microAvgR,
                maxDrawdownInr = mMaxDd
            ),
            tiersJournal = EngineComparisonSide(
                label = "Tiers / Journal",
                closedTrades = indiaJournalEntries.size,
                winRatePercent = tiersWinRate,
                netPnlInr = tiersNet,
                avgR = tiersRStats.avgR,
                maxDrawdownInr = tMaxDd
            )
        )
    }

    fun toJournalCsv(entries: List<TradeJournalEntry>): String {
        val sb = StringBuilder()
        sb.appendLine("closed_at_ist,symbol,segment,side,product,qty,entry,exit,gross_pnl,charges,net_pnl,exit_reason,tags,book,notes")
        entries.sortedBy { it.closedAtMillis }.forEach { e ->
            val dt = Instant.ofEpochMilli(e.closedAtMillis).atZone(MarketClock.IST_ZONE).toLocalDateTime().toString()
            val tags = e.tags.joinToString("|")
            val notes = e.notes.replace("\"", "\"\"").replace('\n', ' ')
            sb.appendLine(
                listOf(
                    dt,
                    e.symbol,
                    e.segment.label,
                    e.side.name,
                    e.productType.shortCode,
                    e.quantity.toString(),
                    e.entryPrice.toPlainString(),
                    e.exitPrice.toPlainString(),
                    e.grossPnl.toPlainString(),
                    e.charges.toPlainString(),
                    e.netPnl.toPlainString(),
                    e.exitReason.label,
                    "\"$tags\"",
                    e.paperBook.shortLabel,
                    "\"$notes\""
                ).joinToString(",")
            )
        }
        return sb.toString()
    }

    fun toFullBackupJson(
        entries: List<TradeJournalEntry>,
        microSlTrades: List<MicroSlTrade>
    ): String {
        val journalJsonLines = entries.sortedBy { it.closedAtMillis }.joinToString(",\n") { e ->
            val dt = MarketClock.formatIstDate(e.closedAtMillis) + " " + MarketClock.formatIstTime(e.closedAtMillis)
            val safeNotes = escapeJson(e.notes)
            val tagsJson = e.tags.joinToString(",") { "\"${escapeJson(it)}\"" }
            """    {
      "id": "${escapeJson(e.id)}",
      "closedAtIst": "$dt",
      "symbol": "${escapeJson(e.symbol)}",
      "segment": "${e.segment.label}",
      "side": "${e.side.name}",
      "qty": ${e.quantity},
      "entry": ${e.entryPrice.toPlainString()},
      "exit": ${e.exitPrice.toPlainString()},
      "grossPnl": ${e.grossPnl.toPlainString()},
      "charges": ${e.charges.toPlainString()},
      "netPnl": ${e.netPnl.toPlainString()},
      "exitReason": "${escapeJson(e.exitReason.label)}",
      "book": "${escapeJson(e.paperBook.id)}",
      "tags": [$tagsJson],
      "notes": "$safeNotes"
    }"""
        }
        val microJson = runCatching { prettyJson.encodeToString(microSlTrades) }.getOrDefault("[]")
        val exportedAt = MarketClock.formatCurrentIstClock()
        return """{
  "app": "RuVaiRa Fintech",
  "exportedAtIst": "$exportedAt",
  "journalCount": ${entries.size},
  "microSlCount": ${microSlTrades.size},
  "journalTrades": [
$journalJsonLines
  ],
  "microSlTrades": $microJson
}"""
    }

    fun formatR(r: Double): String = String.format(Locale.US, "%+.2fR", r)

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")
}
