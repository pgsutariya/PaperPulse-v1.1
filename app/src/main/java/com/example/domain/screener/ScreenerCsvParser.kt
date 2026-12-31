package com.example.domain.screener

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure-Kotlin RFC-4180-safe CSV parser for AMFI ranks, stock fundamentals, and dividend history.
 * Missing or blank numeric values always parse as null so they surface as "UNKNOWN", never a pass.
 */
object ScreenerCsvParser {

    private val DATE_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH)
    )

    fun parseAmfiRanks(csvText: String): Map<String, AmfiRankEntry> {
        val rows = parseRows(csvText)
        if (rows.isEmpty()) return emptyMap()
        val header = rows.first().map(::normKey)
        val out = LinkedHashMap<String, AmfiRankEntry>()
        for (cols in rows.drop(1)) {
            val map = rowToMap(header, cols)
            val symbol = map.firstNonBlank("symbol", "ticker", "nse_symbol")?.uppercase(Locale.ENGLISH) ?: continue
            val rank = map.firstNonBlank("amfi_rank", "rank")?.toIntOrNull() ?: continue
            if (rank <= 0) continue
            val company = map.firstNonBlank("company_name", "company", "name") ?: symbol
            val isBfsi = parseBool(map.firstNonBlank("is_bfsi", "bfsi", "bank_nbfc"))
            val asOf = map.firstNonBlank("as_of_date", "data_date", "date").orEmpty()
            out[symbol] = AmfiRankEntry(
                symbol = symbol,
                rank = rank,
                companyName = company,
                isBfsi = isBfsi,
                asOfDate = asOf
            )
        }
        return out
    }

    fun parseFundamentals(csvText: String): List<ScreenerStockInput> {
        val rows = parseRows(csvText)
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map(::normKey)
        val out = mutableListOf<ScreenerStockInput>()
        for (cols in rows.drop(1)) {
            val map = rowToMap(header, cols)
            val symbol = map.firstNonBlank("symbol", "ticker", "nse_symbol")?.uppercase(Locale.ENGLISH) ?: continue
            out += ScreenerStockInput(
                symbol = symbol,
                companyName = map.firstNonBlank("company_name", "company", "name"),
                sector = map.firstNonBlank("sector", "industry"),
                isBfsi = parseBool(map.firstNonBlank("is_bfsi", "bfsi", "bank_nbfc")),
                currentPrice = map.firstDouble("current_price", "price", "ltp"),
                priceChange12mPct = map.firstDouble("price_change_12m_pct", "return_12m_pct", "change_1y_pct", "1y_return_pct"),
                marketCapCr = map.firstDouble("market_cap_cr", "market_cap", "mcap_cr", "mcap"),
                peRatio = map.firstDouble("pe_ratio", "pe", "p/e"),
                roePct = map.firstDouble("roe_pct", "roe", "roe_percent"),
                eps = map.firstDouble("eps", "eps_ttm"),
                fiiHoldingPct = map.firstDouble("fii_holding_pct", "fii_pct", "fii"),
                promoterHoldingPct = map.firstDouble("promoter_holding_pct", "promoter_pct", "promoter"),
                promoterPledgePct = map.firstDouble("promoter_pledge_pct", "pledge_pct", "pledge"),
                profitGrowth3yPct = map.firstDouble("profit_growth_3y_pct", "3y_profit_growth_pct", "profit_cagr_3y"),
                salesGrowth3yPct = map.firstDouble("sales_growth_3y_pct", "3y_sales_growth_pct", "sales_cagr_3y", "revenue_growth_3y_pct"),
                debtToEquity = map.firstDouble("debt_to_equity", "debt_equity", "de", "d/e"),
                interestCoverage = map.firstDouble("interest_coverage", "icr"),
                ocf3yCumCr = map.firstDouble("ocf_3y_cum_cr", "ocf_3y_cr", "operating_cash_flow_3y_cr", "ocf_3y"),
                netProfit3yCumCr = map.firstDouble("net_profit_3y_cum_cr", "net_profit_3y_cr", "pat_3y_cr", "net_profit_3y"),
                otherIncomeCr = map.firstDouble("other_income_cr", "other_income"),
                pbtCr = map.firstDouble("pbt_cr", "profit_before_tax_cr", "pbt"),
                pegRatio = map.firstDouble("peg_ratio", "peg"),
                payoutRatio3yAvgPct = map.firstDouble("payout_ratio_3y_avg_pct", "payout_3y_avg_pct", "payout_3y_pct", "payout_ratio_pct", "payout_ratio"),
                payoutRatioLatestPct = map.firstDouble("payout_ratio_latest_pct", "payout_latest_pct", "latest_payout_pct"),
                source = map.firstNonBlank("source") ?: "manual_csv",
                dataDate = map.firstNonBlank("data_date", "as_of_date", "date").orEmpty()
            )
        }
        return out
    }

    fun parseDividends(csvText: String): List<DividendEntry> {
        val rows = parseRows(csvText)
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map(::normKey)
        val out = mutableListOf<DividendEntry>()
        for (cols in rows.drop(1)) {
            val map = rowToMap(header, cols)
            val symbol = map.firstNonBlank("symbol", "ticker", "nse_symbol")?.uppercase(Locale.ENGLISH) ?: continue
            val exDateStr = map.firstNonBlank("ex_date", "exdate", "date") ?: continue
            val exDate = parseDate(exDateStr) ?: continue
            val dps = map.firstDouble("dps", "dividend_per_share", "amount") ?: continue
            if (dps <= 0.0) continue
            val rawType = (map.firstNonBlank("type", "dividend_type", "kind") ?: "regular").lowercase(Locale.ENGLISH)
            val isSpecial = rawType.contains("special") || rawType.contains("interim_special") || parseBool(map.firstNonBlank("is_special"))
            val source = map.firstNonBlank("source") ?: "manual_csv"
            val dataDate = map.firstNonBlank("data_date", "as_of_date") ?: ScreenerFormatters.formatDate(exDate)
            out += DividendEntry(
                symbol = symbol,
                exDate = exDate,
                dps = dps,
                isSpecial = isSpecial,
                source = source,
                dataDate = dataDate
            )
        }
        return out
    }

    fun parseDate(raw: String): LocalDate? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        for (fmt in DATE_FORMATS) {
            val parsed = runCatching { LocalDate.parse(trimmed, fmt) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    internal fun parseRows(csvText: String): List<List<String>> {
        val text = csvText.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes -> {
                    if (c == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            field.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        field.append(c)
                    }
                }
                c == '"' -> inQuotes = true
                c == ',' -> {
                    row.add(field.toString().trim())
                    field.setLength(0)
                }
                c == '\n' || c == '\r' -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') {
                        i++
                    }
                    row.add(field.toString().trim())
                    field.setLength(0)
                    if (row.any { it.isNotEmpty() }) {
                        rows.add(row)
                    }
                    row = mutableListOf()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString().trim())
            if (row.any { it.isNotEmpty() }) {
                rows.add(row)
            }
        }
        return rows
    }

    private fun normKey(raw: String): String =
        raw.trim().lowercase(Locale.ENGLISH)
            .replace(" ", "_")
            .replace("-", "_")

    private fun rowToMap(header: List<String>, cols: List<String>): Map<String, String> {
        val map = HashMap<String, String>(header.size)
        for (idx in header.indices) {
            val value = cols.getOrNull(idx)?.trim().orEmpty()
            map[header[idx]] = value
        }
        return map
    }

    private fun Map<String, String>.firstNonBlank(vararg keys: String): String? {
        for (k in keys) {
            val v = this[k]?.trim()
            if (!v.isNullOrEmpty() && !v.equals("na", ignoreCase = true) && !v.equals("n/a", ignoreCase = true) && !v.equals("null", ignoreCase = true) && v != "-") {
                return v
            }
        }
        return null
    }

    private fun Map<String, String>.firstDouble(vararg keys: String): Double? {
        val raw = firstNonBlank(*keys) ?: return null
        val cleaned = raw
            .replace("₹", "")
            .replace(",", "")
            .replace("%", "")
            .trim()
        return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun parseBool(raw: String?): Boolean {
        val v = raw?.trim()?.lowercase(Locale.ENGLISH) ?: return false
        return v == "true" || v == "1" || v == "yes" || v == "y"
    }
}
