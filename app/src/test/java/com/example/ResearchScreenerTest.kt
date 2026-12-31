package com.example

import com.example.domain.screener.AmfiRankEntry
import com.example.domain.screener.CapTier
import com.example.domain.screener.DividendEntry
import com.example.domain.screener.DividendPreset
import com.example.domain.screener.DividendScreenerEngine
import com.example.domain.screener.FilterStatus
import com.example.domain.screener.FundamentalScreenerEngine
import com.example.domain.screener.ScreenerCsvParser
import com.example.domain.screener.ScreenerStockInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Pure-JVM tests for the standalone read-only Fundamental & Dividend Screener engines.
 */
class ResearchScreenerTest {

    private val asOf = LocalDate.of(2026, 12, 30)

    // --------------------------------------------------------- AMFI Cap Tier Boundaries

    @Test
    fun `AMFI rank boundaries map accurately to Large, Mid, Small, and Unknown`() {
        assertEquals(CapTier.LARGE, CapTier.fromAmfiRank(1))
        assertEquals(CapTier.LARGE, CapTier.fromAmfiRank(100))
        assertEquals(CapTier.MID, CapTier.fromAmfiRank(101))
        assertEquals(CapTier.MID, CapTier.fromAmfiRank(250))
        assertEquals(CapTier.SMALL, CapTier.fromAmfiRank(251))
        assertEquals(CapTier.SMALL, CapTier.fromAmfiRank(650))
        assertEquals(CapTier.UNKNOWN, CapTier.fromAmfiRank(null))
        assertEquals(CapTier.UNKNOWN, CapTier.fromAmfiRank(0))
    }

    // --------------------------------------------------------- Fundamental Screener Rules

    @Test
    fun `fundamental screener passes only when every non-skipped filter passes`() {
        val stock = ScreenerStockInput(
            symbol = "TESTCO",
            sector = "IT",
            marketCapCr = 5000.0,
            peRatio = 22.0,
            roePct = 28.0,
            eps = 45.0,
            fiiHoldingPct = 5.0,
            promoterHoldingPct = 62.0,
            promoterPledgePct = 0.0,
            profitGrowth3yPct = 25.0,
            salesGrowth3yPct = 20.0,
            debtToEquity = 0.1,
            interestCoverage = 12.0,
            ocf3yCumCr = 420.0,
            netProfit3yCumCr = 400.0,
            otherIncomeCr = 10.0,
            pbtCr = 120.0,
            source = "unit_test",
            dataDate = "30 Dec 2026"
        )
        val res = FundamentalScreenerEngine.evaluate(
            input = stock,
            amfiEntry = AmfiRankEntry("TESTCO", 300, "Test Co Ltd", false, "30 Dec 2026")
        )
        assertEquals(CapTier.SMALL, res.capTier)
        assertEquals(FilterStatus.PASS, res.overallStatus)
        assertEquals(0, res.failCount)
        assertEquals(0, res.unknownCount)
        assertTrue(res.flags.isEmpty())
    }

    @Test
    fun `fundamental screener treats missing data as UNKNOWN and never a pass`() {
        val partial = ScreenerStockInput(
            symbol = "TCS",
            sector = "IT",
            marketCapCr = 890181.0,
            peRatio = 17.05,
            profitGrowth3yPct = 5.3,
            source = "user_provided",
            dataDate = "30 Dec 2026"
        )
        val res = FundamentalScreenerEngine.evaluate(
            input = partial,
            amfiEntry = AmfiRankEntry("TCS", 2, "Tata Consultancy Services Ltd", false, "30 Dec 2026")
        )
        assertEquals(CapTier.LARGE, res.capTier)
        assertEquals(FilterStatus.FAIL, res.overallStatus) // 3Y profit growth 5.3% < 12%
        assertEquals(FilterStatus.PASS, res.filters.first { it.id == "pe" }.status)
        assertEquals(FilterStatus.FAIL, res.filters.first { it.id == "profit_growth_3y" }.status)
        assertEquals(FilterStatus.UNKNOWN, res.filters.first { it.id == "roe" }.status)
        assertEquals(FilterStatus.UNKNOWN, res.filters.first { it.id == "promoter_pledge" }.status)
        assertTrue(res.unknownCount > 0)
    }

    @Test
    fun `fundamental screener skips D_E, OCF_NP, and ICR for banks and NBFCs`() {
        val bank = ScreenerStockInput(
            symbol = "HDFCBANK",
            sector = "Banking",
            isBfsi = true,
            peRatio = 19.0,
            roePct = 19.5,
            eps = 90.0,
            fiiHoldingPct = 40.0,
            promoterPledgePct = 0.0,
            profitGrowth3yPct = 15.0,
            salesGrowth3yPct = 14.0,
            debtToEquity = 6.5, // would fail non-BFSI
            interestCoverage = 1.2,
            source = "unit_test",
            dataDate = "30 Dec 2026"
        )
        val res = FundamentalScreenerEngine.evaluate(
            input = bank,
            amfiEntry = AmfiRankEntry("HDFCBANK", 1, "HDFC Bank Ltd", true, "30 Dec 2026")
        )
        assertTrue(res.isBfsi)
        assertEquals(FundamentalScreenerEngine.BFSI_REVIEW_LABEL, res.bfsiReviewLabel)
        assertEquals(FilterStatus.SKIPPED_BFSI, res.filters.first { it.id == "debt_equity" }.status)
        assertEquals(FilterStatus.SKIPPED_BFSI, res.filters.first { it.id == "ocf_np_3y" }.status)
        assertEquals(FilterStatus.SKIPPED_BFSI, res.filters.first { it.id == "interest_coverage" }.status)
        assertEquals(FilterStatus.PASS, res.overallStatus)
    }

    @Test
    fun `other income above 15pct of PBT and PEG above 1_5 flag without rejecting`() {
        val stock = ScreenerStockInput(
            symbol = "FLAGGED",
            sector = "IT",
            marketCapCr = 200000.0,
            peRatio = 30.0,
            roePct = 24.0,
            eps = 50.0,
            fiiHoldingPct = 18.0,
            promoterPledgePct = 0.0,
            profitGrowth3yPct = 15.0, // PEG = 30 / 15 = 2.0 > 1.5
            salesGrowth3yPct = 14.0,
            debtToEquity = 0.1,
            interestCoverage = 20.0,
            ocf3yCumCr = 1000.0,
            netProfit3yCumCr = 900.0,
            otherIncomeCr = 40.0,
            pbtCr = 200.0, // 20% > 15%
            source = "unit_test",
            dataDate = "30 Dec 2026"
        )
        val res = FundamentalScreenerEngine.evaluate(
            input = stock,
            amfiEntry = AmfiRankEntry("FLAGGED", 20, "Flagged Ltd", false, "30 Dec 2026")
        )
        assertEquals(FilterStatus.PASS, res.overallStatus)
        assertTrue(res.flags.any { it.code == "HIGH_OTHER_INCOME" })
        assertTrue(res.flags.any { it.code == "HIGH_PEG" })
    }

    // --------------------------------------------------------- Dividend Screener Rules

    @Test
    fun `special dividends are excluded from pass_fail yield and shown separately`() {
        val stock = ScreenerStockInput(
            symbol = "SPEC",
            sector = "FMCG",
            currentPrice = 100.0,
            priceChange12mPct = 5.0,
            marketCapCr = 10000.0,
            peRatio = 20.0,
            roePct = 25.0,
            debtToEquity = 0.1,
            profitGrowth3yPct = 12.0,
            promoterPledgePct = 0.0,
            payoutRatio3yAvgPct = 50.0,
            source = "unit_test",
            dataDate = "30 Dec 2026"
        )
        // Regular 12M = 1.50 (1.50% -> FAILS >= 2.5%), Special = 5.00 (5.00% -> excluded!)
        val divs = listOf(
            DividendEntry("SPEC", LocalDate.of(2026, 8, 10), 1.50, isSpecial = false, "unit_test", "10 Aug 2026"),
            DividendEntry("SPEC", LocalDate.of(2026, 9, 10), 5.00, isSpecial = true, "unit_test", "10 Sep 2026"),
            DividendEntry("SPEC", LocalDate.of(2025, 8, 10), 2.00, isSpecial = false, "unit_test", "10 Aug 2025"),
            DividendEntry("SPEC", LocalDate.of(2024, 8, 10), 1.80, isSpecial = false, "unit_test", "10 Aug 2024")
        )
        val res = DividendScreenerEngine.evaluate(stock, divs, DividendPreset.SAFE_DIVIDEND, asOf)
        assertEquals(1.50, res.regularDividend12mDps!!, 1e-6)
        assertEquals(1.50, res.regularDividend12mYieldPct!!, 1e-6)
        assertEquals(5.00, res.specialDividend12mDps!!, 1e-6)
        assertEquals(5.00, res.specialDividend12mYieldPct!!, 1e-6)
        assertEquals(3, res.consecutiveDividendYears)
        assertEquals(FilterStatus.FAIL, res.filters.first { it.id == "div_yield" }.status)
        assertEquals(FilterStatus.FAIL, res.overallStatus)
        assertTrue(res.flags.any { it.code == "SPECIAL_DIVIDEND_EXCLUDED" })
    }

    @Test
    fun `dividend screener passes strict quality and flags payout over 100 and 12m price fall`() {
        val stock = ScreenerStockInput(
            symbol = "DIVPASS",
            sector = "IT",
            currentPrice = 100.0,
            priceChange12mPct = -18.0, // flags price-drop-driven yield
            marketCapCr = 50000.0,
            peRatio = 18.0,
            roePct = 28.0,
            debtToEquity = 0.05,
            profitGrowth3yPct = 14.0,
            promoterPledgePct = 0.0,
            payoutRatio3yAvgPct = 60.0,
            payoutRatioLatestPct = 112.0, // flags payout > 100%
            source = "unit_test",
            dataDate = "30 Dec 2026"
        )
        val divs = listOf(
            DividendEntry("DIVPASS", LocalDate.of(2026, 6, 15), 4.0, false, "unit_test", "15 Jun 2026"),
            DividendEntry("DIVPASS", LocalDate.of(2025, 6, 15), 3.5, false, "unit_test", "15 Jun 2025")
        )
        val res = DividendScreenerEngine.evaluate(
            input = stock,
            dividends = divs,
            preset = DividendPreset.STRICT_QUALITY,
            asOfDate = asOf,
            manualRiskNote = "Concession expiry risk in 2028"
        )
        assertEquals(FilterStatus.PASS, res.overallStatus)
        assertEquals(2, res.consecutiveDividendYears)
        assertEquals("Concession expiry risk in 2028", res.manualRiskNote)
        assertTrue(res.flags.any { it.code == "PAYOUT_OVER_100" })
        assertTrue(res.flags.any { it.code == "YIELD_FROM_PRICE_FALL" })
    }

    @Test
    fun `dividend screener returns UNKNOWN for missing data and skips D_E for BFSI`() {
        val targets = listOf("INFY", "ITC", "COALINDIA", "POWERGRID", "CASTROLIND", "GPPL")
        for (sym in targets) {
            val res = DividendScreenerEngine.evaluate(
                input = ScreenerStockInput(symbol = sym, source = "csv_import_needed"),
                dividends = emptyList(),
                preset = DividendPreset.SAFE_DIVIDEND,
                asOfDate = asOf
            )
            assertEquals("$sym must be UNKNOWN without data", FilterStatus.UNKNOWN, res.overallStatus)
            assertNull(res.regularDividend12mYieldPct)
            assertEquals(0, res.consecutiveDividendYears)
        }

        val bank = ScreenerStockInput(
            symbol = "ICICIBANK",
            sector = "Banking",
            isBfsi = true,
            currentPrice = 100.0,
            roePct = 20.0,
            profitGrowth3yPct = 12.0,
            payoutRatio3yAvgPct = 40.0,
            debtToEquity = 7.0
        )
        val bankDivs = listOf(DividendEntry("ICICIBANK", LocalDate.of(2026, 7, 1), 3.0, false, "unit_test", "01 Jul 2026"))
        val bankRes = DividendScreenerEngine.evaluate(bank, bankDivs, DividendPreset.SAFE_DIVIDEND, asOf)
        assertEquals(FilterStatus.SKIPPED_BFSI, bankRes.filters.first { it.id == "debt_equity" }.status)
        assertEquals(DividendScreenerEngine.BFSI_REVIEW_LABEL, bankRes.bfsiReviewLabel)
        assertEquals(FilterStatus.PASS, bankRes.overallStatus)
    }

    @Test
    fun `CSV parser handles quoted values, missing blanks as null, and special dividend rows`() {
        val fundCsv = """
            symbol,company_name,pe_ratio,roe_pct,source,data_date
            "TCS","Tata Consultancy, Ltd",17.05,,user_provided,30 Dec 2026
        """.trimIndent()
        val parsedFund = ScreenerCsvParser.parseFundamentals(fundCsv)
        assertEquals(1, parsedFund.size)
        assertEquals("Tata Consultancy, Ltd", parsedFund[0].companyName)
        assertEquals(17.05, parsedFund[0].peRatio!!, 1e-6)
        assertNull(parsedFund[0].roePct)

        val divCsv = """
            symbol,ex_date,dps,type,source,data_date
            ITC,2026-05-20,7.50,regular,manual_csv,20 May 2026
            COALINDIA,2026-08-05,5.00,special,manual_csv,05 Aug 2026
        """.trimIndent()
        val parsedDiv = ScreenerCsvParser.parseDividends(divCsv)
        assertEquals(2, parsedDiv.size)
        assertFalse(parsedDiv[0].isSpecial)
        assertTrue(parsedDiv[1].isSpecial)
        assertNotNull(parsedDiv[0].exDate)
    }
}
