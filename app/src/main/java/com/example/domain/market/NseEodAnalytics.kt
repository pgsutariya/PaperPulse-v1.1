package com.example.domain.market

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** MWPL restriction state following NSE F&O rules (>=95% enters ban; >=80% is watch). */
@Serializable
enum class MwplStatus(val label: String) {
    BANNED("BANNED"),
    WATCH("WATCH"),
    NORMAL("NORMAL")
}

/** Single F&O Ban List / MWPL utilization row. */
@Serializable
data class BanMwplEntry(
    val symbol: String,
    val mwplPercent: Double = 0.0,
    val status: MwplStatus = MwplStatus.NORMAL,
    val limitShares: Long = 0L,
    val openInterestShares: Long = 0L
)

/** Official NSE participant-wise open interest row (Client / DII / FII / Pro). */
@Serializable
data class ParticipantOiRow(
    val clientType: String,
    val futureIndexLong: Long = 0L,
    val futureIndexShort: Long = 0L,
    val futureStockLong: Long = 0L,
    val futureStockShort: Long = 0L,
    val optionIndexCallLong: Long = 0L,
    val optionIndexCallShort: Long = 0L,
    val optionIndexPutLong: Long = 0L,
    val optionIndexPutShort: Long = 0L
) {
    val netIndexFutures: Long get() = futureIndexLong - futureIndexShort
    val netStockFutures: Long get() = futureStockLong - futureStockShort
    val netIndexCalls: Long get() = optionIndexCallLong - optionIndexCallShort
    val netIndexPuts: Long get() = optionIndexPutLong - optionIndexPutShort

    /** Long-to-total ratio (`L / (L + S) * 100`) for Index Futures positioning. */
    val indexFuturesLongPct: Double
        get() {
            val total = futureIndexLong + futureIndexShort
            return if (total > 0L) (futureIndexLong.toDouble() / total.toDouble()) * 100.0 else 50.0
        }
}

/** Monthly futures Rollover % & Roll Cost derived from Bhavcopy contracts. */
@Serializable
data class RolloverRow(
    val symbol: String,
    val nearExpiry: String,
    val nextExpiry: String,
    val nearClose: Double,
    val nextClose: Double,
    val nearOi: Long,
    val nextPlusFarOi: Long,
    val rolloverPercent: Double,
    val rollCostPoints: Double,
    val rollCostPercent: Double
)

/** Single corporate board-meeting / quarterly earnings entry from NSE Result Calendar CSV. */
@Serializable
data class ResultCalendarEntry(
    val symbol: String,
    val companyName: String = "",
    val meetingDate: String,
    val purpose: String = "",
    val daysAway: Int = 0
)

/** Monthly return matrix row (12 values Jan..Dec in %) for Seasonality analytics. */
@Serializable
data class SeasonalityRow(
    val symbol: String,
    val monthlyAvgReturns: List<Double> = emptyList(),
    val winRatePct: Double = 0.0,
    val bestMonth: String = "",
    val worstMonth: String = ""
)

/** 90-day historical futures/options open interest cycle & percentile summary. */
@Serializable
data class HistoricalOi90dRow(
    val symbol: String,
    val latestOi: Long,
    val minOi90d: Long,
    val maxOi90d: Long,
    val oiPercentile: Double,
    val changePct5d: Double = 0.0,
    val sampleDays: Int = 0
)

/** Combined Phase 3 companion snapshot served at `/nse_eod.json` or imported from CSV. */
@Serializable
data class NseEodSnapshot(
    val asOfDate: String = "",
    val updatedAtIso: String = "",
    val sourceLabel: String = "",
    val banMwpl: List<BanMwplEntry> = emptyList(),
    val participantOi: List<ParticipantOiRow> = emptyList(),
    val rollovers: List<RolloverRow> = emptyList(),
    val resultCalendar: List<ResultCalendarEntry> = emptyList(),
    val seasonality: List<SeasonalityRow> = emptyList(),
    val historicalOi90d: List<HistoricalOi90dRow> = emptyList()
) {
    val isEmpty: Boolean
        get() = banMwpl.isEmpty() && participantOi.isEmpty() && rollovers.isEmpty() &&
            resultCalendar.isEmpty() && seasonality.isEmpty() && historicalOi90d.isEmpty()

    companion object {
        val EMPTY = NseEodSnapshot()
    }
}

/**
 * Pure-Kotlin Phase 3 NSE EOD CSV parsers and rollover calculator.
 * Supports:
 * - NSE `fo_secban.csv` (Ban list)
 * - NSE MWPL utilization CSV
 * - NSE `fao_participant_oi_DDMMYYYY.csv`
 * - NSE F&O Bhavcopy CSV (both legacy `SYMBOL,EXPIRY_DT,CLOSE,OPEN_INT` and UDiFF `TckrSymb,XpryDt,ClsPric,OpnIntrst`)
 * - Companion daemon JSON payload (`/nse_eod.json`)
 */
object NseEodAnalytics {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun decodeSnapshotJson(rawJson: String): Result<NseEodSnapshot> = runCatching {
        json.decodeFromString(NseEodSnapshot.serializer(), rawJson)
    }

    /** Parses standard NSE `fo_secban.csv` lines (e.g. `1,SAIL` or `SAIL`). */
    fun parseBanListCsv(csvText: String): List<BanMwplEntry> {
        val seen = LinkedHashSet<String>()
        val results = mutableListOf<BanMwplEntry>()
        csvText.removePrefix("\uFEFF").lineSequence().forEach { line ->
            val clean = line.trim()
            if (clean.isEmpty()) return@forEach
            val low = clean.lowercase(Locale.US)
            if ("securities in ban" in low || "security" in low || "symbol" in low) return@forEach
            val parts = splitCsvLine(clean).filter { it.isNotBlank() }
            val rawSym = parts.lastOrNull()?.trim().orEmpty()
                .replace(Regex("^\\d+[.)\\-\\s]*"), "")
                .uppercase(Locale.US)
            if (rawSym.isEmpty() || !rawSym.matches(Regex("^[A-Z0-9&\\-]+$")) || !seen.add(rawSym)) {
                return@forEach
            }
            results.add(
                BanMwplEntry(
                    symbol = rawSym,
                    mwplPercent = 95.0,
                    status = MwplStatus.BANNED
                )
            )
        }
        return results
    }

    /** Parses an MWPL CSV containing symbol, MWPL limit, open interest, or MWPL %. */
    fun parseMwplCsv(csvText: String): List<BanMwplEntry> {
        val lines = csvText.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val headers = splitCsvLine(lines.first()).map { normalizeHeader(it) }
        val symIdx = findColumn(headers, "nse symbol", "symbol", "scrip")
        if (symIdx < 0) return emptyList()
        val limitIdx = findColumn(headers, "mwpl", "market wide position limit")
        val oiIdx = findColumn(headers, "open interest", "nse open interest")
        val pctIdx = findColumn(headers, "mwpl %", "% of mwpl", "mwpl_pct")

        return lines.drop(1).mapNotNull { line ->
            val cols = splitCsvLine(line)
            val sym = cols.getOrNull(symIdx)?.trim()?.uppercase(Locale.US).orEmpty()
            if (sym.isEmpty()) return@mapNotNull null
            val limit = parseDouble(cols.getOrNull(limitIdx)).toLong()
            val oi = parseDouble(cols.getOrNull(oiIdx)).toLong()
            var pct = parseDouble(cols.getOrNull(pctIdx))
            if (pct <= 0.0 && limit > 0L && oi > 0L) {
                pct = (oi.toDouble() / limit.toDouble()) * 100.0
            }
            val status = when {
                pct >= 95.0 -> MwplStatus.BANNED
                pct >= 80.0 -> MwplStatus.WATCH
                else -> MwplStatus.NORMAL
            }
            BanMwplEntry(
                symbol = sym,
                mwplPercent = pct,
                status = status,
                limitShares = limit,
                openInterestShares = oi
            )
        }.sortedByDescending { it.mwplPercent }
    }

    /** Parses official NSE `fao_participant_oi_*.csv` into Client/DII/FII/Pro rows. */
    fun parseParticipantOiCsv(csvText: String): List<ParticipantOiRow> {
        val lines = csvText.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        val headerLineIdx = lines.indexOfFirst { it.lowercase(Locale.US).contains("client type") }
        if (headerLineIdx < 0 || headerLineIdx >= lines.lastIndex) return emptyList()

        val headers = splitCsvLine(lines[headerLineIdx]).map { normalizeHeader(it) }
        val clientIdx = findColumn(headers, "client type")
        val fiLongIdx = findColumn(headers, "future index long")
        val fiShortIdx = findColumn(headers, "future index short")
        val fsLongIdx = findColumn(headers, "future stock long")
        val fsShortIdx = findColumn(headers, "future stock short")
        val ciLongIdx = findColumn(headers, "option index call long")
        val ciShortIdx = findColumn(headers, "option index call short")
        val piLongIdx = findColumn(headers, "option index put long")
        val piShortIdx = findColumn(headers, "option index put short")
        if (clientIdx < 0) return emptyList()

        return lines.drop(headerLineIdx + 1).mapNotNull { line ->
            val cols = splitCsvLine(line)
            val client = cols.getOrNull(clientIdx)?.trim().orEmpty()
            if (client.isEmpty() || client.equals("TOTAL", ignoreCase = true)) return@mapNotNull null
            ParticipantOiRow(
                clientType = client,
                futureIndexLong = parseLong(cols.getOrNull(fiLongIdx)),
                futureIndexShort = parseLong(cols.getOrNull(fiShortIdx)),
                futureStockLong = parseLong(cols.getOrNull(fsLongIdx)),
                futureStockShort = parseLong(cols.getOrNull(fsShortIdx)),
                optionIndexCallLong = parseLong(cols.getOrNull(ciLongIdx)),
                optionIndexCallShort = parseLong(cols.getOrNull(ciShortIdx)),
                optionIndexPutLong = parseLong(cols.getOrNull(piLongIdx)),
                optionIndexPutShort = parseLong(cols.getOrNull(piShortIdx))
            )
        }
    }

    /** Computes near- vs next-expiry Rollover % & Roll Cost from legacy or UDiFF Bhavcopy CSV. */
    fun computeRolloverFromBhavcopyCsv(csvText: String): List<RolloverRow> {
        val lines = csvText.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val headers = splitCsvLine(lines.first()).map { normalizeHeader(it) }
        val instIdx = findColumn(headers, "instrument", "fininstrmtp")
        val symIdx = findColumn(headers, "symbol", "tckrsymb")
        val expIdx = findColumn(headers, "expiry_dt", "xprydt")
        val closeIdx = findColumn(headers, "close", "clspric")
        val oiIdx = findColumn(headers, "open_int", "opnintrst")
        if (instIdx < 0 || symIdx < 0 || expIdx < 0 || oiIdx < 0) return emptyList()

        data class Contract(val expiry: String, val sortKey: String, val close: Double, val oi: Long)

        val grouped = LinkedHashMap<String, MutableList<Contract>>()
        lines.drop(1).forEach { line ->
            val cols = splitCsvLine(line)
            val inst = cols.getOrNull(instIdx)?.trim()?.uppercase(Locale.US).orEmpty()
            if (inst !in setOf("FUTIDX", "FUTSTK", "IDF", "STF")) return@forEach
            val sym = cols.getOrNull(symIdx)?.trim()?.uppercase(Locale.US).orEmpty()
            val exp = cols.getOrNull(expIdx)?.trim().orEmpty()
            val oi = parseLong(cols.getOrNull(oiIdx))
            val closePx = parseDouble(cols.getOrNull(closeIdx))
            if (sym.isEmpty() || exp.isEmpty() || oi <= 0L) return@forEach
            grouped.getOrPut(sym) { mutableListOf() }.add(Contract(exp, expirySortKey(exp), closePx, oi))
        }

        return grouped.mapNotNull { (sym, contracts) ->
            if (contracts.size < 2) return@mapNotNull null
            contracts.sortBy { it.sortKey }
            val near = contracts[0]
            val next = contracts[1]
            val totalOi = contracts.sumOf { it.oi }
            val nextPlusFar = contracts.drop(1).sumOf { it.oi }
            val rollPct = if (totalOi > 0L) (nextPlusFar.toDouble() / totalOi.toDouble()) * 100.0 else 0.0
            val costPts = next.close - near.close
            val costPct = if (near.close > 0.0) (costPts / near.close) * 100.0 else 0.0
            RolloverRow(
                symbol = sym,
                nearExpiry = near.expiry,
                nextExpiry = next.expiry,
                nearClose = near.close,
                nextClose = next.close,
                nearOi = near.oi,
                nextPlusFarOi = nextPlusFar,
                rolloverPercent = rollPct,
                rollCostPoints = costPts,
                rollCostPercent = costPct
            )
        }.sortedByDescending { it.rolloverPercent }
    }

    /**
     * Parses NSE corporate board-meeting / Result Calendar CSV.
     * Supports columns like: `SYMBOL, COMPANY, PURPOSE, MEETING DATE` (or `DATE`).
     */
    fun parseResultCalendarCsv(
        csvText: String,
        today: LocalDate = LocalDate.now()
    ): List<ResultCalendarEntry> {
        val lines = csvText.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val headers = splitCsvLine(lines.first()).map { normalizeHeader(it) }
        val symIdx = findColumn(headers, "symbol", "nse symbol", "scrip")
        val dateIdx = findColumn(headers, "meeting date", "bm_date", "result date", "date")
        if (symIdx < 0 || dateIdx < 0) return emptyList()
        val compIdx = findColumn(headers, "company", "company name")
        val purposeIdx = findColumn(headers, "purpose", "subject", "agenda")

        return lines.drop(1).mapNotNull { line ->
            val cols = splitCsvLine(line)
            val sym = cols.getOrNull(symIdx)?.trim()?.uppercase(Locale.US).orEmpty()
            val rawDate = cols.getOrNull(dateIdx)?.trim().orEmpty()
            if (sym.isEmpty() || rawDate.isEmpty()) return@mapNotNull null
            val isoDate = expirySortKey(rawDate)
            val parsedDate = runCatching { LocalDate.parse(isoDate) }.getOrNull()
            val daysAway = if (parsedDate != null) {
                java.time.temporal.ChronoUnit.DAYS.between(today, parsedDate).toInt()
            } else 0
            ResultCalendarEntry(
                symbol = sym,
                companyName = cols.getOrNull(compIdx)?.trim().orEmpty(),
                meetingDate = isoDate,
                purpose = cols.getOrNull(purposeIdx)?.trim().orEmpty().ifBlank { "Financial Results" },
                daysAway = daysAway
            )
        }.sortedWith(compareBy<ResultCalendarEntry> { it.meetingDate }.thenBy { it.symbol })
    }

    private val MONTH_NAMES = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /**
     * Parses a Seasonality Matrix CSV containing columns `SYMBOL, JAN, FEB, ..., DEC`
     * (and optional `WIN_RATE` column; otherwise computed as % of positive months).
     */
    fun parseSeasonalityCsv(csvText: String): List<SeasonalityRow> {
        val lines = csvText.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val headers = splitCsvLine(lines.first()).map { normalizeHeader(it) }
        val symIdx = findColumn(headers, "symbol", "sector", "scrip", "name")
        if (symIdx < 0) return emptyList()
        val monthIndices = MONTH_NAMES.map { m ->
            val mLow = m.lowercase(Locale.US)
            headers.indexOfFirst { it == mLow || it.startsWith("$mLow ") || it.startsWith("${mLow}_") }
        }
        if (monthIndices.count { it >= 0 } < 3) return emptyList()
        val winIdx = findColumn(headers, "win rate", "win_rate", "winrate", "pos %")

        return lines.drop(1).mapNotNull { line ->
            val cols = splitCsvLine(line)
            val sym = cols.getOrNull(symIdx)?.trim()?.uppercase(Locale.US).orEmpty()
            if (sym.isEmpty()) return@mapNotNull null
            val returns = monthIndices.map { idx ->
                if (idx >= 0) parseDouble(cols.getOrNull(idx)) else 0.0
            }
            val presentPairs = monthIndices.mapIndexedNotNull { i, colIdx ->
                if (colIdx >= 0) MONTH_NAMES[i] to returns[i] else null
            }
            val computedWin = if (presentPairs.isNotEmpty()) {
                (presentPairs.count { it.second > 0.0 }.toDouble() / presentPairs.size.toDouble()) * 100.0
            } else 0.0
            val winRate = if (winIdx >= 0 && !cols.getOrNull(winIdx).isNullOrBlank()) {
                parseDouble(cols.getOrNull(winIdx))
            } else computedWin
            val best = presentPairs.maxByOrNull { it.second }?.first.orEmpty()
            val worst = presentPairs.minByOrNull { it.second }?.first.orEmpty()
            SeasonalityRow(
                symbol = sym,
                monthlyAvgReturns = returns,
                winRatePct = winRate,
                bestMonth = best,
                worstMonth = worst
            )
        }.sortedByDescending { it.winRatePct }
    }

    /**
     * Parses Historical 90-Day OI CSV. Accepts either:
     * - Pre-aggregated rows (`SYMBOL, LATEST_OI, MIN_OI, MAX_OI, PERCENTILE, CHG_5D_PCT`), OR
     * - Daily time-series rows (`DATE, SYMBOL, OPEN_INT` / `OI`) grouped into 90-day percentiles.
     */
    fun parseHistoricalOiCsv(csvText: String): List<HistoricalOi90dRow> {
        val lines = csvText.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.size < 2) return emptyList()
        val headers = splitCsvLine(lines.first()).map { normalizeHeader(it) }
        val symIdx = findColumn(headers, "symbol", "tckrsymb", "scrip")
        if (symIdx < 0) return emptyList()

        val latestIdx = findColumn(headers, "latest_oi", "latest oi", "current oi")
        val minIdx = findColumn(headers, "min_oi", "min oi", "min90d")
        val maxIdx = findColumn(headers, "max_oi", "max oi", "max90d")
        if (latestIdx >= 0 && minIdx >= 0 && maxIdx >= 0) {
            val pctIdx = findColumn(headers, "percentile", "oi_pct", "oi percentile")
            val chg5Idx = findColumn(headers, "chg_5d", "5d chg", "change_5d", "delta5d")
            val daysIdx = findColumn(headers, "days", "sample_days", "sessions")
            return lines.drop(1).mapNotNull { line ->
                val cols = splitCsvLine(line)
                val sym = cols.getOrNull(symIdx)?.trim()?.uppercase(Locale.US).orEmpty()
                if (sym.isEmpty()) return@mapNotNull null
                val latest = parseLong(cols.getOrNull(latestIdx))
                val minOi = parseLong(cols.getOrNull(minIdx))
                val maxOi = parseLong(cols.getOrNull(maxIdx))
                val pct = if (pctIdx >= 0 && !cols.getOrNull(pctIdx).isNullOrBlank()) {
                    parseDouble(cols.getOrNull(pctIdx)).coerceIn(0.0, 100.0)
                } else {
                    val span = (maxOi - minOi).toDouble()
                    if (span > 0.0) ((latest - minOi).toDouble() / span * 100.0).coerceIn(0.0, 100.0) else 50.0
                }
                HistoricalOi90dRow(
                    symbol = sym,
                    latestOi = latest,
                    minOi90d = minOi,
                    maxOi90d = maxOi,
                    oiPercentile = pct,
                    changePct5d = parseDouble(cols.getOrNull(chg5Idx)),
                    sampleDays = parseLong(cols.getOrNull(daysIdx)).toInt().coerceAtLeast(1)
                )
            }.sortedByDescending { it.oiPercentile }
        }

        val dateIdx = findColumn(headers, "date", "timestamp", "bizdt", "trading date")
        val oiIdx = findColumn(headers, "open_int", "opnintrst", "open interest", "oi")
        if (dateIdx < 0 || oiIdx < 0) return emptyList()

        data class DailyPoint(val sortKey: String, val oi: Long)
        val grouped = LinkedHashMap<String, MutableMap<String, Long>>()
        lines.drop(1).forEach { line ->
            val cols = splitCsvLine(line)
            val sym = cols.getOrNull(symIdx)?.trim()?.uppercase(Locale.US).orEmpty()
            val dt = cols.getOrNull(dateIdx)?.trim().orEmpty()
            val oi = parseLong(cols.getOrNull(oiIdx))
            if (sym.isEmpty() || dt.isEmpty() || oi <= 0L) return@forEach
            val key = expirySortKey(dt)
            val byDate = grouped.getOrPut(sym) { LinkedHashMap() }
            byDate[key] = (byDate[key] ?: 0L) + oi
        }

        return grouped.mapNotNull { (sym, byDate) ->
            val series = byDate.entries
                .map { DailyPoint(it.key, it.value) }
                .sortedBy { it.sortKey }
                .takeLast(90)
            if (series.isEmpty()) return@mapNotNull null
            val latest = series.last().oi
            val minOi = series.minOf { it.oi }
            val maxOi = series.maxOf { it.oi }
            val belowOrEqual = series.count { it.oi <= latest }
            val pct = (belowOrEqual.toDouble() / series.size.toDouble()) * 100.0
            val ref5 = series.getOrNull((series.size - 6).coerceAtLeast(0))?.oi ?: latest
            val chg5 = if (ref5 > 0L) ((latest - ref5).toDouble() / ref5.toDouble()) * 100.0 else 0.0
            HistoricalOi90dRow(
                symbol = sym,
                latestOi = latest,
                minOi90d = minOi,
                maxOi90d = maxOi,
                oiPercentile = pct,
                changePct5d = chg5,
                sampleDays = series.size
            )
        }.sortedByDescending { it.oiPercentile }
    }

    /** Auto-detects any supported NSE EOD CSV format or `/nse_eod.json` and merges it into [existing]. */
    fun mergeAutoDetectedImport(existing: NseEodSnapshot, rawText: String, sourceLabel: String = "Imported File"): Result<NseEodSnapshot> {
        val trimmed = rawText.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Empty file or text."))
        if (trimmed.startsWith("{")) {
            return decodeSnapshotJson(trimmed)
        }
        val firstLineLow = trimmed.lineSequence().firstOrNull().orEmpty().lowercase(Locale.US)
        val low = trimmed.lowercase(Locale.US)
        return when {
            "client type" in low -> {
                val rows = parseParticipantOiCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("No Participant OI rows found."))
                else Result.success(existing.copy(participantOi = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
            "fininstrmtp" in firstLineLow || ("expiry_dt" in firstLineLow && "open_int" in firstLineLow) -> {
                val rows = computeRolloverFromBhavcopyCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("Need at least 2 futures expiries per symbol for rollover %."))
                else Result.success(existing.copy(rollovers = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
            "meeting date" in firstLineLow || "bm_date" in firstLineLow || ("purpose" in firstLineLow && "date" in firstLineLow) -> {
                val rows = parseResultCalendarCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("No Result Calendar rows found."))
                else Result.success(existing.copy(resultCalendar = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
            "jan" in firstLineLow && "feb" in firstLineLow && "dec" in firstLineLow -> {
                val rows = parseSeasonalityCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("No Seasonality matrix rows found."))
                else Result.success(existing.copy(seasonality = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
            ("latest_oi" in firstLineLow && "min_oi" in firstLineLow) ||
                ("date" in firstLineLow && ("open_int" in firstLineLow || "open interest" in firstLineLow || Regex("\\boi\\b").containsMatchIn(firstLineLow))) -> {
                val rows = parseHistoricalOiCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("No Historical 90-Day OI rows found."))
                else Result.success(existing.copy(historicalOi90d = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
            "mwpl" in low -> {
                val rows = parseMwplCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("No MWPL rows found."))
                else Result.success(existing.copy(banMwpl = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
            else -> {
                val rows = parseBanListCsv(trimmed)
                if (rows.isEmpty()) Result.failure(IllegalArgumentException("Unrecognized CSV format. Expected NSE Ban, MWPL, Participant OI, Bhavcopy, Results, Seasonality, or 90D OI CSV."))
                else Result.success(existing.copy(banMwpl = rows, sourceLabel = sourceLabel, asOfDate = todayIso()))
            }
        }
    }

    /** Blocking HTTP GET helper for the companion daemon's `/nse_eod.json` (call on `Dispatchers.IO`). */
    fun fetchFromCompanionUrl(urlString: String): Result<NseEodSnapshot> = runCatching {
        val url = URL(urlString.trim())
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code from companion server: ${body.take(140)}")
            }
            json.decodeFromString(NseEodSnapshot.serializer(), body)
        } finally {
            conn.disconnect()
        }
    }

    private fun normalizeHeader(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")

    private fun findColumn(headers: List<String>, vararg candidates: String): Int {
        for (c in candidates) {
            val idx = headers.indexOfFirst { it == c || it.contains(c) }
            if (idx >= 0) return idx
        }
        return -1
    }

    private fun splitCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    private fun parseDouble(raw: String?): Double {
        val clean = raw?.trim()?.replace(",", "")?.replace("%", "").orEmpty()
        if (clean.isEmpty() || clean == "-") return 0.0
        return clean.toDoubleOrNull() ?: 0.0
    }

    private fun parseLong(raw: String?): Long = parseDouble(raw).toLong()

    private fun expirySortKey(raw: String): String {
        val clean = raw.trim()
        val formats = listOf("yyyy-MM-dd", "dd-MMM-yyyy", "dd-MMM-yy", "ddMMMyyyy")
        for (pat in formats) {
            val parsed = runCatching {
                LocalDate.parse(clean, DateTimeFormatter.ofPattern(pat, Locale.US)).toString()
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return clean
    }

    private fun todayIso(): String = LocalDate.now().toString()
}
