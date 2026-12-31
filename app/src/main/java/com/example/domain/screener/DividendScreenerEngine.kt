package com.example.domain.screener

import java.time.LocalDate
import kotlin.math.abs

/**
 * Pure-Kotlin, read-only dividend screening engine supporting Safe dividend & Strict quality presets.
 *
 * Rules:
 * - Yield = sum(last 12 months regular dividends) / currentPrice * 100.
 * - Special dividends are returned separately and EXCLUDED from pass/fail yield.
 * - Missing data is ALWAYS FilterStatus.UNKNOWN (never a pass).
 * - Flags payout > 100% and yields elevated mainly by a 12M price fall.
 * - Banks & NBFCs skip Debt/Equity and label "separate review".
 */
object DividendScreenerEngine {

    const val BFSI_REVIEW_LABEL = "separate review"

    fun evaluate(
        input: ScreenerStockInput,
        dividends: List<DividendEntry>,
        preset: DividendPreset,
        asOfDate: LocalDate,
        amfiEntry: AmfiRankEntry? = null,
        manualRiskNote: String = "",
        config: DividendScreenerConfig = DividendScreenerConfig()
    ): DividendScreenResult {
        val thresholds = config.forPreset(preset)
        val isBfsi = input.isBfsi || (amfiEntry?.isBfsi == true) || FundamentalScreenerEngine.isBfsiSector(input.sector)
        val companyName = input.companyName?.takeIf { it.isNotBlank() } ?: amfiEntry?.companyName ?: input.symbol
        val sector = input.sector?.takeIf { it.isNotBlank() } ?: if (isBfsi) "BFSI" else "Unknown"
        val src = input.source.ifBlank { "unknown" }
        val dataDate = input.dataDate.ifBlank { amfiEntry?.asOfDate.orEmpty().ifBlank { "Date missing" } }

        val stockDividends = dividends
            .filter { it.symbol.equals(input.symbol, ignoreCase = true) && !it.exDate.isAfter(asOfDate) }
            .sortedByDescending { it.exDate }

        val windowStart = asOfDate.minusYears(1)
        val recent12m = stockDividends.filter { it.exDate.isAfter(windowStart) }
        val hasDividendHistory = stockDividends.isNotEmpty()
        val regular12mDps = if (hasDividendHistory) {
            recent12m.filter { !it.isSpecial }.sumOf { it.dps }
        } else {
            null
        }
        val special12mDps = if (hasDividendHistory) {
            recent12m.filter { it.isSpecial }.sumOf { it.dps }
        } else {
            null
        }

        val price = input.currentPrice?.takeIf { it > 0.0 }
        val regularYieldPct = if (regular12mDps != null && price != null) {
            (regular12mDps / price) * 100.0
        } else {
            null
        }
        val specialYieldPct = if (special12mDps != null && price != null) {
            (special12mDps / price) * 100.0
        } else {
            null
        }

        val divSource = recent12m.firstOrNull()?.source ?: stockDividends.firstOrNull()?.source ?: src
        val divDate = recent12m.firstOrNull()?.exDate?.let(ScreenerFormatters::formatDate)
            ?: stockDividends.firstOrNull()?.exDate?.let(ScreenerFormatters::formatDate)
            ?: dataDate

        val consecutiveYears = countConsecutiveDividendYears(stockDividends, asOfDate)

        val filters = mutableListOf<ScreenerFilterResult>()

        // 1. Regular 12M Dividend Yield (in [min, max])
        filters += evaluateRange(
            id = "div_yield",
            label = "Regular Yield (12M)",
            value = regularYieldPct,
            min = thresholds.minYieldPct,
            max = thresholds.maxYieldPct,
            displayFmt = ScreenerFormatters::formatPercent,
            source = if (regularYieldPct != null) "$divSource / $src" else divSource,
            dataDate = divDate
        )

        // 2. 3Y Avg Payout Ratio (in [min, max])
        filters += evaluateRange(
            id = "payout_3y",
            label = "3Y Avg Payout",
            value = input.payoutRatio3yAvgPct,
            min = thresholds.minPayout3yAvgPct,
            max = thresholds.maxPayout3yAvgPct,
            displayFmt = ScreenerFormatters::formatPercent,
            source = src,
            dataDate = dataDate
        )

        // 3. ROE > min
        filters += evaluateGreaterThan(
            id = "roe",
            label = "ROE %",
            value = input.roePct,
            limit = thresholds.minRoePct,
            displayFmt = ScreenerFormatters::formatPercent,
            source = src,
            dataDate = dataDate
        )

        // 4. Debt / Equity < max (skipped for BFSI)
        filters += if (isBfsi) {
            ScreenerFilterResult(
                id = "debt_equity",
                label = "Debt / Equity",
                status = FilterStatus.SKIPPED_BFSI,
                actualValue = input.debtToEquity,
                displayValue = input.debtToEquity?.let(ScreenerFormatters::formatTwoDecimals) ?: "Skipped",
                thresholdLabel = BFSI_REVIEW_LABEL,
                source = src,
                dataDate = dataDate,
                note = BFSI_REVIEW_LABEL
            )
        } else {
            evaluateLessThan(
                id = "debt_equity",
                label = "Debt / Equity",
                value = input.debtToEquity,
                limit = thresholds.maxDebtToEquity,
                displayFmt = ScreenerFormatters::formatTwoDecimals,
                source = src,
                dataDate = dataDate,
                requirePositive = false
            )
        }

        // 5. 3Y Profit Growth > min
        filters += evaluateGreaterThan(
            id = "profit_growth_3y",
            label = "3Y Profit Growth",
            value = input.profitGrowth3yPct,
            limit = thresholds.minProfitGrowth3yPct,
            displayFmt = ScreenerFormatters::formatPercent,
            source = src,
            dataDate = dataDate
        )

        // Strict quality extras
        thresholds.maxPe?.let { maxPe ->
            filters += evaluateLessThan(
                id = "pe",
                label = "P/E Ratio",
                value = input.peRatio,
                limit = maxPe,
                displayFmt = ScreenerFormatters::formatTwoDecimals,
                source = src,
                dataDate = dataDate,
                requirePositive = true
            )
        }
        thresholds.minMarketCapCr?.let { minMcap ->
            filters += evaluateGreaterThan(
                id = "market_cap",
                label = "Market Cap",
                value = input.marketCapCr,
                limit = minMcap,
                displayFmt = ScreenerFormatters::formatInrCr,
                source = src,
                dataDate = dataDate
            )
        }
        if (thresholds.requireZeroPledge) {
            val pledge = input.promoterPledgePct
            filters += when {
                pledge == null -> ScreenerFilterResult(
                    id = "promoter_pledge",
                    label = "Promoter Pledge",
                    status = FilterStatus.UNKNOWN,
                    actualValue = null,
                    displayValue = "Unknown",
                    thresholdLabel = "= 0.00%",
                    source = src,
                    dataDate = dataDate
                )
                abs(pledge) < 1e-6 -> ScreenerFilterResult(
                    id = "promoter_pledge",
                    label = "Promoter Pledge",
                    status = FilterStatus.PASS,
                    actualValue = pledge,
                    displayValue = ScreenerFormatters.formatPercent(pledge),
                    thresholdLabel = "= 0.00%",
                    source = src,
                    dataDate = dataDate
                )
                else -> ScreenerFilterResult(
                    id = "promoter_pledge",
                    label = "Promoter Pledge",
                    status = FilterStatus.FAIL,
                    actualValue = pledge,
                    displayValue = ScreenerFormatters.formatPercent(pledge),
                    thresholdLabel = "= 0.00%",
                    source = src,
                    dataDate = dataDate
                )
            }
        }

        // Non-rejecting flags
        val flags = mutableListOf<ScreenerFlag>()
        val payoutToCheck = maxOfNullable(input.payoutRatio3yAvgPct, input.payoutRatioLatestPct)
        if (payoutToCheck != null && payoutToCheck > config.payoutFlagPct) {
            flags += ScreenerFlag(
                code = "PAYOUT_OVER_100",
                label = "Payout > ${ScreenerFormatters.formatTwoDecimals(config.payoutFlagPct)}%",
                detail = "Payout reached ${ScreenerFormatters.formatPercent(payoutToCheck)}"
            )
        }
        val chg12m = input.priceChange12mPct
        if (chg12m != null && chg12m <= config.priceDropYieldFlagPct && (regularYieldPct ?: 0.0) >= thresholds.minYieldPct) {
            flags += ScreenerFlag(
                code = "YIELD_FROM_PRICE_FALL",
                label = "Yield rose mainly from 12M price fall",
                detail = "12M price change ${ScreenerFormatters.formatPercent(chg12m)} inflated regular yield to ${ScreenerFormatters.formatPercent(regularYieldPct ?: 0.0)}"
            )
        }
        if (special12mDps != null && special12mDps > 0.0) {
            flags += ScreenerFlag(
                code = "SPECIAL_DIVIDEND_EXCLUDED",
                label = "Special dividend excluded from yield",
                detail = "Special DPS ${ScreenerFormatters.formatInrPrice(special12mDps)}" +
                    (specialYieldPct?.let { " (${ScreenerFormatters.formatPercent(it)})" } ?: "")
            )
        }

        val activeFilters = filters.filter { it.status != FilterStatus.SKIPPED_BFSI }
        val passCount = activeFilters.count { it.status == FilterStatus.PASS }
        val failCount = activeFilters.count { it.status == FilterStatus.FAIL }
        val unknownCount = activeFilters.count { it.status == FilterStatus.UNKNOWN }

        val overall = when {
            failCount > 0 -> FilterStatus.FAIL
            unknownCount > 0 -> FilterStatus.UNKNOWN
            activeFilters.isNotEmpty() && passCount == activeFilters.size -> FilterStatus.PASS
            else -> FilterStatus.UNKNOWN
        }

        return DividendScreenResult(
            symbol = input.symbol,
            companyName = companyName,
            sector = sector,
            preset = preset,
            isBfsi = isBfsi,
            bfsiReviewLabel = if (isBfsi) BFSI_REVIEW_LABEL else null,
            overallStatus = overall,
            currentPrice = price,
            regularDividend12mDps = regular12mDps,
            regularDividend12mYieldPct = regularYieldPct,
            specialDividend12mDps = special12mDps,
            specialDividend12mYieldPct = specialYieldPct,
            consecutiveDividendYears = consecutiveYears,
            lastExDate = stockDividends.firstOrNull()?.exDate?.let(ScreenerFormatters::formatDate),
            filters = filters,
            flags = flags,
            manualRiskNote = manualRiskNote.trim(),
            passCount = passCount,
            failCount = failCount,
            unknownCount = unknownCount,
            source = src,
            dataDate = dataDate
        )
    }

    internal fun countConsecutiveDividendYears(entries: List<DividendEntry>, asOfDate: LocalDate): Int {
        if (entries.isEmpty()) return 0
        val years = entries.filter { !it.exDate.isAfter(asOfDate) && it.dps > 0.0 }.map { it.exDate.year }.toSet()
        if (years.isEmpty()) return 0
        var cursor = if (asOfDate.year in years) asOfDate.year else asOfDate.year - 1
        var streak = 0
        while (cursor in years) {
            streak++
            cursor--
        }
        return streak
    }

    private fun evaluateRange(
        id: String,
        label: String,
        value: Double?,
        min: Double,
        max: Double,
        displayFmt: (Double) -> String,
        source: String,
        dataDate: String
    ): ScreenerFilterResult {
        val threshold = "${ScreenerFormatters.formatTwoDecimals(min)}%–${ScreenerFormatters.formatTwoDecimals(max)}%"
        if (value == null) {
            return ScreenerFilterResult(id, label, FilterStatus.UNKNOWN, null, "Unknown", threshold, source, dataDate)
        }
        val status = if (value in min..max) FilterStatus.PASS else FilterStatus.FAIL
        return ScreenerFilterResult(id, label, status, value, displayFmt(value), threshold, source, dataDate)
    }

    private fun evaluateGreaterThan(
        id: String,
        label: String,
        value: Double?,
        limit: Double,
        displayFmt: (Double) -> String,
        source: String,
        dataDate: String
    ): ScreenerFilterResult {
        val threshold = "> ${displayFmt(limit)}"
        if (value == null) {
            return ScreenerFilterResult(id, label, FilterStatus.UNKNOWN, null, "Unknown", threshold, source, dataDate)
        }
        val status = if (value > limit) FilterStatus.PASS else FilterStatus.FAIL
        return ScreenerFilterResult(id, label, status, value, displayFmt(value), threshold, source, dataDate)
    }

    private fun evaluateLessThan(
        id: String,
        label: String,
        value: Double?,
        limit: Double,
        displayFmt: (Double) -> String,
        source: String,
        dataDate: String,
        requirePositive: Boolean
    ): ScreenerFilterResult {
        val threshold = "< ${displayFmt(limit)}"
        if (value == null || (requirePositive && value <= 0.0)) {
            return ScreenerFilterResult(
                id,
                label,
                FilterStatus.UNKNOWN,
                value,
                value?.let(displayFmt) ?: "Unknown",
                threshold,
                source,
                dataDate
            )
        }
        val status = if (value < limit) FilterStatus.PASS else FilterStatus.FAIL
        return ScreenerFilterResult(id, label, status, value, displayFmt(value), threshold, source, dataDate)
    }

    private fun maxOfNullable(a: Double?, b: Double?): Double? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }
}
