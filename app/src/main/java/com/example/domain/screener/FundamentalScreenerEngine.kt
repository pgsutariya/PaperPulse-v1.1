package com.example.domain.screener

import kotlin.math.abs

/**
 * Pure-Kotlin, read-only fundamental stock screener.
 *
 * Rules:
 * - Cap tier comes strictly from AMFI rank: 1-100 Large, 101-250 Mid, 251+ Small.
 * - Missing data is ALWAYS FilterStatus.UNKNOWN (never a pass).
 * - Overall result is PASS only if every non-skipped filter is PASS.
 * - Banks & NBFCs skip D/E, 3Y OCF/Net Profit, and Interest Coverage and show "needs separate BFSI review".
 * - Other income > 15% of PBT and PEG > 1.5 are surfaced as flags without rejecting the stock.
 */
object FundamentalScreenerEngine {

    const val BFSI_REVIEW_LABEL = "needs separate BFSI review"

    fun evaluate(
        input: ScreenerStockInput,
        amfiEntry: AmfiRankEntry?,
        config: FundamentalThresholdsConfig = FundamentalThresholdsConfig()
    ): FundamentalScreenResult {
        val rank = amfiEntry?.rank
        val tier = CapTier.fromAmfiRank(rank)
        val thresholds = config.forTier(tier)
        val isBfsi = input.isBfsi || (amfiEntry?.isBfsi == true) || isBfsiSector(input.sector)
        val companyName = input.companyName?.takeIf { it.isNotBlank() } ?: amfiEntry?.companyName ?: input.symbol
        val sector = input.sector?.takeIf { it.isNotBlank() } ?: if (isBfsi) "BFSI" else "Unknown"
        val dateLabel = input.dataDate.ifBlank { amfiEntry?.asOfDate.orEmpty().ifBlank { "Date missing" } }
        val src = input.source.ifBlank { "unknown" }

        val filters = mutableListOf<ScreenerFilterResult>()

        // 1. P/E < threshold
        filters += evaluateLessThan(
            id = "pe",
            label = "P/E Ratio",
            value = input.peRatio,
            limit = thresholds?.maxPe,
            displayFmt = { ScreenerFormatters.formatTwoDecimals(it) },
            limitFmt = { "< ${ScreenerFormatters.formatTwoDecimals(it)}" },
            source = src,
            dataDate = dateLabel,
            requirePositive = true
        )

        // 2. ROE % > threshold
        filters += evaluateGreaterThan(
            id = "roe",
            label = "ROE %",
            value = input.roePct,
            limit = thresholds?.minRoePct,
            displayFmt = { ScreenerFormatters.formatPercent(it) },
            limitFmt = { "> ${ScreenerFormatters.formatPercent(it)}" },
            source = src,
            dataDate = dateLabel
        )

        // 3. 3Y Profit Growth % > threshold
        filters += evaluateGreaterThan(
            id = "profit_growth_3y",
            label = "3Y Profit Growth",
            value = input.profitGrowth3yPct,
            limit = thresholds?.minProfitGrowth3yPct,
            displayFmt = { ScreenerFormatters.formatPercent(it) },
            limitFmt = { "> ${ScreenerFormatters.formatPercent(it)}" },
            source = src,
            dataDate = dateLabel
        )

        // 4. 3Y Sales Growth % > threshold
        filters += evaluateGreaterThan(
            id = "sales_growth_3y",
            label = "3Y Sales Growth",
            value = input.salesGrowth3yPct,
            limit = thresholds?.minSalesGrowth3yPct,
            displayFmt = { ScreenerFormatters.formatPercent(it) },
            limitFmt = { "> ${ScreenerFormatters.formatPercent(it)}" },
            source = src,
            dataDate = dateLabel
        )

        // 5. Debt / Equity < threshold (skipped for BFSI)
        filters += if (isBfsi) {
            skippedBfsiFilter("debt_equity", "Debt / Equity", input.debtToEquity, src, dateLabel)
        } else {
            evaluateLessThan(
                id = "debt_equity",
                label = "Debt / Equity",
                value = input.debtToEquity,
                limit = thresholds?.maxDebtToEquity,
                displayFmt = { ScreenerFormatters.formatTwoDecimals(it) },
                limitFmt = { "< ${ScreenerFormatters.formatTwoDecimals(it)}" },
                source = src,
                dataDate = dateLabel,
                requirePositive = false
            )
        }

        // 6. Operating cash flow / Net profit, 3Y cumulative > threshold (skipped for BFSI)
        val ocfToNpRatio = if (input.ocf3yCumCr != null && input.netProfit3yCumCr != null && input.netProfit3yCumCr > 0.0) {
            input.ocf3yCumCr / input.netProfit3yCumCr
        } else {
            null
        }
        filters += if (isBfsi) {
            skippedBfsiFilter("ocf_np_3y", "OCF / Net Profit (3Y)", ocfToNpRatio, src, dateLabel)
        } else {
            evaluateGreaterThan(
                id = "ocf_np_3y",
                label = "OCF / Net Profit (3Y)",
                value = ocfToNpRatio,
                limit = thresholds?.minOcfToNetProfit3y,
                displayFmt = { ScreenerFormatters.formatTwoDecimals(it) },
                limitFmt = { "> ${ScreenerFormatters.formatTwoDecimals(it)}" },
                source = src,
                dataDate = dateLabel
            )
        }

        // 7. FII % > threshold
        filters += evaluateGreaterThan(
            id = "fii",
            label = "FII Holding",
            value = input.fiiHoldingPct,
            limit = thresholds?.minFiiHoldingPct,
            displayFmt = { ScreenerFormatters.formatPercent(it) },
            limitFmt = { "> ${ScreenerFormatters.formatPercent(it)}" },
            source = src,
            dataDate = dateLabel
        )

        // 8. Interest Coverage > threshold (skipped for BFSI)
        filters += if (isBfsi) {
            skippedBfsiFilter("interest_coverage", "Interest Coverage", input.interestCoverage, src, dateLabel)
        } else {
            evaluateGreaterThan(
                id = "interest_coverage",
                label = "Interest Coverage",
                value = input.interestCoverage,
                limit = thresholds?.minInterestCoverage,
                displayFmt = { "${ScreenerFormatters.formatTwoDecimals(it)}x" },
                limitFmt = { "> ${ScreenerFormatters.formatTwoDecimals(it)}x" },
                source = src,
                dataDate = dateLabel
            )
        }

        // 9. EPS > 0 (all tiers)
        filters += evaluateGreaterThan(
            id = "eps",
            label = "EPS",
            value = input.eps,
            limit = 0.0,
            displayFmt = { ScreenerFormatters.formatInrPrice(it) },
            limitFmt = { "> 0.00" },
            source = src,
            dataDate = dateLabel
        )

        // 10. Promoter pledge == 0 (all tiers)
        filters += when {
            input.promoterPledgePct == null -> ScreenerFilterResult(
                id = "promoter_pledge",
                label = "Promoter Pledge",
                status = FilterStatus.UNKNOWN,
                actualValue = null,
                displayValue = "Unknown",
                thresholdLabel = "= 0.00%",
                source = src,
                dataDate = dateLabel
            )
            abs(input.promoterPledgePct) < 1e-6 -> ScreenerFilterResult(
                id = "promoter_pledge",
                label = "Promoter Pledge",
                status = FilterStatus.PASS,
                actualValue = input.promoterPledgePct,
                displayValue = ScreenerFormatters.formatPercent(input.promoterPledgePct),
                thresholdLabel = "= 0.00%",
                source = src,
                dataDate = dateLabel
            )
            else -> ScreenerFilterResult(
                id = "promoter_pledge",
                label = "Promoter Pledge",
                status = FilterStatus.FAIL,
                actualValue = input.promoterPledgePct,
                displayValue = ScreenerFormatters.formatPercent(input.promoterPledgePct),
                thresholdLabel = "= 0.00%",
                source = src,
                dataDate = dateLabel
            )
        }

        // 11 & 12. Small cap only: Promoter holding > 50%, Market cap >= ₹1,500 Cr
        if (tier == CapTier.SMALL && thresholds != null) {
            thresholds.minPromoterHoldingPct?.let { minProm ->
                filters += evaluateGreaterThan(
                    id = "promoter_holding",
                    label = "Promoter Holding",
                    value = input.promoterHoldingPct,
                    limit = minProm,
                    displayFmt = { ScreenerFormatters.formatPercent(it) },
                    limitFmt = { "> ${ScreenerFormatters.formatPercent(it)}" },
                    source = src,
                    dataDate = dateLabel
                )
            }
            thresholds.minMarketCapCr?.let { minMcap ->
                filters += evaluateAtLeast(
                    id = "market_cap",
                    label = "Market Cap",
                    value = input.marketCapCr,
                    limit = minMcap,
                    displayFmt = { ScreenerFormatters.formatInrCr(it) },
                    limitFmt = { ">= ${ScreenerFormatters.formatInrCr(it)}" },
                    source = src,
                    dataDate = dateLabel
                )
            }
        }

        // Non-rejecting flags
        val flags = mutableListOf<ScreenerFlag>()
        if (input.otherIncomeCr != null && input.pbtCr != null && input.pbtCr > 0.0) {
            val pct = (input.otherIncomeCr / input.pbtCr) * 100.0
            if (pct > config.otherIncomePctOfPbtFlag) {
                flags += ScreenerFlag(
                    code = "HIGH_OTHER_INCOME",
                    label = "Other income > ${ScreenerFormatters.formatTwoDecimals(config.otherIncomePctOfPbtFlag)}% of PBT",
                    detail = "Other income ${ScreenerFormatters.formatInrCr(input.otherIncomeCr)} / PBT ${ScreenerFormatters.formatInrCr(input.pbtCr)} = ${ScreenerFormatters.formatPercent(pct)}"
                )
            }
        }
        val effectivePeg = input.pegRatio ?: run {
            val pe = input.peRatio
            val pg = input.profitGrowth3yPct
            if (pe != null && pe > 0.0 && pg != null && pg > 0.0) pe / pg else null
        }
        if (effectivePeg != null && effectivePeg > config.pegFlag) {
            flags += ScreenerFlag(
                code = "HIGH_PEG",
                label = "PEG > ${ScreenerFormatters.formatTwoDecimals(config.pegFlag)}",
                detail = "PEG = ${ScreenerFormatters.formatTwoDecimals(effectivePeg)}"
            )
        }

        val activeFilters = filters.filter { it.status != FilterStatus.SKIPPED_BFSI }
        val passCount = activeFilters.count { it.status == FilterStatus.PASS }
        val failCount = activeFilters.count { it.status == FilterStatus.FAIL }
        val unknownCount = activeFilters.count { it.status == FilterStatus.UNKNOWN }

        val overall = when {
            tier == CapTier.UNKNOWN -> if (failCount > 0) FilterStatus.FAIL else FilterStatus.UNKNOWN
            failCount > 0 -> FilterStatus.FAIL
            unknownCount > 0 -> FilterStatus.UNKNOWN
            activeFilters.isNotEmpty() && passCount == activeFilters.size -> FilterStatus.PASS
            else -> FilterStatus.UNKNOWN
        }

        return FundamentalScreenResult(
            symbol = input.symbol,
            companyName = companyName,
            sector = sector,
            amfiRank = rank,
            capTier = tier,
            isBfsi = isBfsi,
            bfsiReviewLabel = if (isBfsi) BFSI_REVIEW_LABEL else null,
            overallStatus = overall,
            filters = filters,
            flags = flags,
            passCount = passCount,
            failCount = failCount,
            unknownCount = unknownCount,
            source = src,
            dataDate = dateLabel
        )
    }

    private fun evaluateLessThan(
        id: String,
        label: String,
        value: Double?,
        limit: Double?,
        displayFmt: (Double) -> String,
        limitFmt: (Double) -> String,
        source: String,
        dataDate: String,
        requirePositive: Boolean
    ): ScreenerFilterResult {
        val thresholdText = limit?.let(limitFmt) ?: "AMFI tier unknown"
        if (value == null || limit == null || (requirePositive && value <= 0.0)) {
            return ScreenerFilterResult(
                id = id,
                label = label,
                status = FilterStatus.UNKNOWN,
                actualValue = value,
                displayValue = value?.let(displayFmt) ?: "Unknown",
                thresholdLabel = thresholdText,
                source = source,
                dataDate = dataDate
            )
        }
        val status = if (value < limit) FilterStatus.PASS else FilterStatus.FAIL
        return ScreenerFilterResult(
            id = id,
            label = label,
            status = status,
            actualValue = value,
            displayValue = displayFmt(value),
            thresholdLabel = thresholdText,
            source = source,
            dataDate = dataDate
        )
    }

    private fun evaluateGreaterThan(
        id: String,
        label: String,
        value: Double?,
        limit: Double?,
        displayFmt: (Double) -> String,
        limitFmt: (Double) -> String,
        source: String,
        dataDate: String
    ): ScreenerFilterResult {
        val thresholdText = limit?.let(limitFmt) ?: "AMFI tier unknown"
        if (value == null || limit == null) {
            return ScreenerFilterResult(
                id = id,
                label = label,
                status = FilterStatus.UNKNOWN,
                actualValue = null,
                displayValue = "Unknown",
                thresholdLabel = thresholdText,
                source = source,
                dataDate = dataDate
            )
        }
        val status = if (value > limit) FilterStatus.PASS else FilterStatus.FAIL
        return ScreenerFilterResult(
            id = id,
            label = label,
            status = status,
            actualValue = value,
            displayValue = displayFmt(value),
            thresholdLabel = thresholdText,
            source = source,
            dataDate = dataDate
        )
    }

    private fun evaluateAtLeast(
        id: String,
        label: String,
        value: Double?,
        limit: Double?,
        displayFmt: (Double) -> String,
        limitFmt: (Double) -> String,
        source: String,
        dataDate: String
    ): ScreenerFilterResult {
        val thresholdText = limit?.let(limitFmt) ?: "AMFI tier unknown"
        if (value == null || limit == null) {
            return ScreenerFilterResult(
                id = id,
                label = label,
                status = FilterStatus.UNKNOWN,
                actualValue = null,
                displayValue = "Unknown",
                thresholdLabel = thresholdText,
                source = source,
                dataDate = dataDate
            )
        }
        val status = if (value >= limit) FilterStatus.PASS else FilterStatus.FAIL
        return ScreenerFilterResult(
            id = id,
            label = label,
            status = status,
            actualValue = value,
            displayValue = displayFmt(value),
            thresholdLabel = thresholdText,
            source = source,
            dataDate = dataDate
        )
    }

    private fun skippedBfsiFilter(
        id: String,
        label: String,
        actual: Double?,
        source: String,
        dataDate: String
    ): ScreenerFilterResult = ScreenerFilterResult(
        id = id,
        label = label,
        status = FilterStatus.SKIPPED_BFSI,
        actualValue = actual,
        displayValue = actual?.let(ScreenerFormatters::formatTwoDecimals) ?: "Skipped",
        thresholdLabel = BFSI_REVIEW_LABEL,
        source = source,
        dataDate = dataDate,
        note = BFSI_REVIEW_LABEL
    )

    internal fun isBfsiSector(sector: String?): Boolean {
        val s = sector?.lowercase().orEmpty()
        return s.contains("bank") || s.contains("nbfc") || s.contains("bfsi") || s.contains("financial service")
    }
}
