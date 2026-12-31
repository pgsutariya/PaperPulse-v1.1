package com.example.domain.screener

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class CapTier(val label: String, val rangeLabel: String) {
    LARGE("Large Cap", "AMFI Rank 1–100"),
    MID("Mid Cap", "AMFI Rank 101–250"),
    SMALL("Small Cap", "AMFI Rank 251+"),
    UNKNOWN("Unranked", "Missing AMFI Rank");

    companion object {
        fun fromAmfiRank(rank: Int?): CapTier = when {
            rank == null || rank <= 0 -> UNKNOWN
            rank <= 100 -> LARGE
            rank <= 250 -> MID
            else -> SMALL
        }
    }
}

enum class FilterStatus(val label: String) {
    PASS("PASS"),
    FAIL("FAIL"),
    UNKNOWN("UNKNOWN"),
    SKIPPED_BFSI("SKIPPED")
}

data class ScreenerFilterResult(
    val id: String,
    val label: String,
    val status: FilterStatus,
    val actualValue: Double?,
    val displayValue: String,
    val thresholdLabel: String,
    val source: String,
    val dataDate: String,
    val note: String? = null
)

data class ScreenerFlag(
    val code: String,
    val label: String,
    val detail: String
)

@Serializable
data class TierThresholds(
    val maxPe: Double,
    val minRoePct: Double,
    val minProfitGrowth3yPct: Double,
    val minSalesGrowth3yPct: Double,
    val maxDebtToEquity: Double,
    val minOcfToNetProfit3y: Double,
    val minFiiHoldingPct: Double,
    val minInterestCoverage: Double,
    val minPromoterHoldingPct: Double? = null,
    val minMarketCapCr: Double? = null
)

@Serializable
data class FundamentalThresholdsConfig(
    val large: TierThresholds = TierThresholds(
        maxPe = 35.0,
        minRoePct = 18.0,
        minProfitGrowth3yPct = 12.0,
        minSalesGrowth3yPct = 10.0,
        maxDebtToEquity = 0.5,
        minOcfToNetProfit3y = 0.9,
        minFiiHoldingPct = 10.0,
        minInterestCoverage = 5.0
    ),
    val mid: TierThresholds = TierThresholds(
        maxPe = 30.0,
        minRoePct = 22.0,
        minProfitGrowth3yPct = 18.0,
        minSalesGrowth3yPct = 15.0,
        maxDebtToEquity = 0.4,
        minOcfToNetProfit3y = 0.8,
        minFiiHoldingPct = 3.0,
        minInterestCoverage = 5.0
    ),
    val small: TierThresholds = TierThresholds(
        maxPe = 25.0,
        minRoePct = 25.0,
        minProfitGrowth3yPct = 22.0,
        minSalesGrowth3yPct = 18.0,
        maxDebtToEquity = 0.25,
        minOcfToNetProfit3y = 0.8,
        minFiiHoldingPct = 1.0,
        minInterestCoverage = 6.0,
        minPromoterHoldingPct = 50.0,
        minMarketCapCr = 1500.0
    ),
    val otherIncomePctOfPbtFlag: Double = 15.0,
    val pegFlag: Double = 1.5
) {
    fun forTier(tier: CapTier): TierThresholds? = when (tier) {
        CapTier.LARGE -> large
        CapTier.MID -> mid
        CapTier.SMALL -> small
        CapTier.UNKNOWN -> null
    }
}

enum class DividendPreset(val label: String) {
    SAFE_DIVIDEND("Safe dividend"),
    STRICT_QUALITY("Strict quality")
}

@Serializable
data class DividendPresetThresholds(
    val minYieldPct: Double,
    val maxYieldPct: Double,
    val minPayout3yAvgPct: Double,
    val maxPayout3yAvgPct: Double,
    val minRoePct: Double,
    val maxDebtToEquity: Double,
    val minProfitGrowth3yPct: Double,
    val maxPe: Double? = null,
    val minMarketCapCr: Double? = null,
    val requireZeroPledge: Boolean = false
)

@Serializable
data class DividendScreenerConfig(
    val safeDividend: DividendPresetThresholds = DividendPresetThresholds(
        minYieldPct = 2.5,
        maxYieldPct = 8.0,
        minPayout3yAvgPct = 30.0,
        maxPayout3yAvgPct = 90.0,
        minRoePct = 18.0,
        maxDebtToEquity = 0.5,
        minProfitGrowth3yPct = 8.0
    ),
    val strictQuality: DividendPresetThresholds = DividendPresetThresholds(
        minYieldPct = 2.5,
        maxYieldPct = 8.0,
        minPayout3yAvgPct = 35.0,
        maxPayout3yAvgPct = 90.0,
        minRoePct = 22.0,
        maxDebtToEquity = 0.25,
        minProfitGrowth3yPct = 10.0,
        maxPe = 25.0,
        minMarketCapCr = 2000.0,
        requireZeroPledge = true
    ),
    val payoutFlagPct: Double = 100.0,
    val priceDropYieldFlagPct: Double = -10.0
) {
    fun forPreset(preset: DividendPreset): DividendPresetThresholds = when (preset) {
        DividendPreset.SAFE_DIVIDEND -> safeDividend
        DividendPreset.STRICT_QUALITY -> strictQuality
    }
}

@Serializable
data class ScreenerConfig(
    val fundamentals: FundamentalThresholdsConfig = FundamentalThresholdsConfig(),
    val dividends: DividendScreenerConfig = DividendScreenerConfig()
)

data class AmfiRankEntry(
    val symbol: String,
    val rank: Int,
    val companyName: String,
    val isBfsi: Boolean,
    val asOfDate: String
)

data class DividendEntry(
    val symbol: String,
    val exDate: LocalDate,
    val dps: Double,
    val isSpecial: Boolean,
    val source: String,
    val dataDate: String
)

data class ScreenerStockInput(
    val symbol: String,
    val companyName: String? = null,
    val sector: String? = null,
    val isBfsi: Boolean = false,
    val currentPrice: Double? = null,
    val priceChange12mPct: Double? = null,
    val marketCapCr: Double? = null,
    val peRatio: Double? = null,
    val roePct: Double? = null,
    val eps: Double? = null,
    val fiiHoldingPct: Double? = null,
    val promoterHoldingPct: Double? = null,
    val promoterPledgePct: Double? = null,
    val profitGrowth3yPct: Double? = null,
    val salesGrowth3yPct: Double? = null,
    val debtToEquity: Double? = null,
    val interestCoverage: Double? = null,
    val ocf3yCumCr: Double? = null,
    val netProfit3yCumCr: Double? = null,
    val otherIncomeCr: Double? = null,
    val pbtCr: Double? = null,
    val pegRatio: Double? = null,
    val payoutRatio3yAvgPct: Double? = null,
    val payoutRatioLatestPct: Double? = null,
    val source: String = "manual_csv",
    val dataDate: String = ""
)

data class FundamentalScreenResult(
    val symbol: String,
    val companyName: String,
    val sector: String,
    val amfiRank: Int?,
    val capTier: CapTier,
    val isBfsi: Boolean,
    val bfsiReviewLabel: String?,
    val overallStatus: FilterStatus,
    val filters: List<ScreenerFilterResult>,
    val flags: List<ScreenerFlag>,
    val passCount: Int,
    val failCount: Int,
    val unknownCount: Int,
    val source: String,
    val dataDate: String
)

data class DividendScreenResult(
    val symbol: String,
    val companyName: String,
    val sector: String,
    val preset: DividendPreset,
    val isBfsi: Boolean,
    val bfsiReviewLabel: String?,
    val overallStatus: FilterStatus,
    val currentPrice: Double?,
    val regularDividend12mDps: Double?,
    val regularDividend12mYieldPct: Double?,
    val specialDividend12mDps: Double?,
    val specialDividend12mYieldPct: Double?,
    val consecutiveDividendYears: Int,
    val lastExDate: String?,
    val filters: List<ScreenerFilterResult>,
    val flags: List<ScreenerFlag>,
    val manualRiskNote: String,
    val passCount: Int,
    val failCount: Int,
    val unknownCount: Int,
    val source: String,
    val dataDate: String
)

object ScreenerFormatters {
    private val DISPLAY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)

    fun formatDate(date: LocalDate): String = date.format(DISPLAY_DATE)

    fun formatTwoDecimals(value: Double): String = String.format(Locale.ENGLISH, "%.2f", value)

    fun formatPercent(value: Double): String = String.format(Locale.ENGLISH, "%.2f%%", value)

    fun formatInrCr(value: Double): String = String.format(Locale.ENGLISH, "₹%,.2f Cr", value)

    fun formatInrPrice(value: Double): String = String.format(Locale.ENGLISH, "₹%,.2f", value)
}
