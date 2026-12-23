package com.example

import com.example.domain.hub.ToolAvailability
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.market.MwplStatus
import com.example.domain.market.NseEodAnalytics
import com.example.domain.market.NseEodSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NseEodAnalyticsTest {

    @Test
    fun parsesBanListAndMwplCsvAccurately() {
        val banCsv = """
            Securities in Ban For Trade Date 20-DEC-2026:
            1,SAIL
            2,IDEA
            3,ZEEL
        """.trimIndent()
        val banned = NseEodAnalytics.parseBanListCsv(banCsv)
        assertEquals(3, banned.size)
        assertEquals(listOf("SAIL", "IDEA", "ZEEL"), banned.map { it.symbol })
        assertTrue(banned.all { it.status == MwplStatus.BANNED })

        val mwplCsv = """
            NSE Symbol,MWPL,Open Interest,MWPL %
            SAIL,1000000,975000,
            HINDCOPPER,1000000,860000,86.0
            RELIANCE,5000000,2000000,40.0
        """.trimIndent()
        val mwpl = NseEodAnalytics.parseMwplCsv(mwplCsv)
        assertEquals(3, mwpl.size)
        assertEquals(MwplStatus.BANNED, mwpl[0].status)
        assertEquals(97.5, mwpl[0].mwplPercent, 0.01)
        assertEquals(MwplStatus.WATCH, mwpl[1].status)
        assertEquals(MwplStatus.NORMAL, mwpl[2].status)
    }

    @Test
    fun parsesParticipantOiCsvAndComputesNetPositions() {
        val partCsv = """
            Participant wise Open Interest (no. of contracts) as on 20-Dec-2026
            Client Type,Future Index Long,Future Index Short,Future Stock Long,Future Stock Short,Option Index Call Long,Option Index Call Short,Option Index Put Long,Option Index Put Short
            Client,180000,120000,1500000,400000,900000,1000000,800000,950000
            DII,60000,40000,100000,1900000,2000,0,50000,10000
            FII,45000,95000,1400000,1000000,400000,350000,500000,300000
            TOTAL,285000,255000,3000000,3300000,1302000,1350000,1350000,1260000
        """.trimIndent()
        val rows = NseEodAnalytics.parseParticipantOiCsv(partCsv)
        assertEquals("TOTAL row should be excluded", 3, rows.size)
        val fii = rows.first { it.clientType == "FII" }
        assertEquals(-50_000L, fii.netIndexFutures)
        assertEquals(50_000L, fii.netIndexCalls)
        assertEquals(200_000L, fii.netIndexPuts)
        assertTrue(fii.indexFuturesLongPct < 35.0)
    }

    @Test
    fun computesRolloverFromLegacyAndUdiffBhavcopy() {
        val legacyBhav = """
            INSTRUMENT,SYMBOL,EXPIRY_DT,CLOSE,OPEN_INT
            FUTIDX,NIFTY,26-Dec-2026,24000,4000000
            FUTIDX,NIFTY,30-Jan-2027,24180,6000000
            FUTSTK,RELIANCE,26-Dec-2026,1250,2000000
            FUTSTK,RELIANCE,30-Jan-2027,1260,8000000
            OPTIDX,NIFTY,26-Dec-2026,150,9000000
        """.trimIndent()
        val rows = NseEodAnalytics.computeRolloverFromBhavcopyCsv(legacyBhav)
        assertEquals(2, rows.size)
        // RELIANCE has 80% rollover, NIFTY has 60%
        assertEquals("RELIANCE", rows[0].symbol)
        assertEquals(80.0, rows[0].rolloverPercent, 0.01)
        assertEquals(10.0, rows[0].rollCostPoints, 0.01)
        assertEquals("NIFTY", rows[1].symbol)
        assertEquals(60.0, rows[1].rolloverPercent, 0.01)
        assertEquals(180.0, rows[1].rollCostPoints, 0.01)

        val udiffBhav = """
            FinInstrmTp,TckrSymb,XpryDt,ClsPric,OpnIntrst
            IDF,BANKNIFTY,2026-12-26,51500,1000000
            IDF,BANKNIFTY,2027-01-30,51850,3000000
        """.trimIndent()
        val udiffRows = NseEodAnalytics.computeRolloverFromBhavcopyCsv(udiffBhav)
        assertEquals(1, udiffRows.size)
        assertEquals("BANKNIFTY", udiffRows[0].symbol)
        assertEquals(75.0, udiffRows[0].rolloverPercent, 0.01)
        assertEquals(350.0, udiffRows[0].rollCostPoints, 0.01)
    }

    @Test
    fun autoDetectMergeAndJsonDecodeAndToolHubPromotions() {
        val merged = NseEodAnalytics.mergeAutoDetectedImport(
            NseEodSnapshot.EMPTY,
            "1,SAIL\n2,PNB",
            "Test"
        ).getOrThrow()
        assertEquals(2, merged.banMwpl.size)

        listOf(
            "mkt_ban_list",
            "mkt_participant_oi",
            "opt_rollover",
            "mkt_result_cal",
            "res_seasonality",
            "res_historical_oi"
        ).forEach { id ->
            val item = ToolHubRegistry.items.first { it.id == id }
            assertEquals("Expected $id to be LIVE", ToolAvailability.LIVE, item.availability)
            assertNotNull("Expected destination for $id", item.destination)
        }
    }

    @Test
    fun parsesResultCalendarSeasonalityAndHistoricalOi90d() {
        val resultsCsv = """
            SYMBOL,COMPANY,PURPOSE,MEETING DATE
            TCS,Tata Consultancy Services,Q3 Financial Results,2026-12-23
            INFY,Infosys Ltd,Quarterly Earnings,2026-12-28
        """.trimIndent()
        val cal = NseEodAnalytics.parseResultCalendarCsv(
            resultsCsv,
            today = java.time.LocalDate.of(2026, 12, 20)
        )
        assertEquals(2, cal.size)
        assertEquals("TCS", cal[0].symbol)
        assertEquals(3, cal[0].daysAway)
        assertEquals(8, cal[1].daysAway)

        val seasonCsv = """
            SYMBOL,Jan,Feb,Mar,Apr,May,Jun,Jul,Aug,Sep,Oct,Nov,Dec
            NIFTY,1.2,-0.5,2.1,1.8,0.6,1.5,2.4,-0.8,0.4,1.9,2.8,1.1
        """.trimIndent()
        val season = NseEodAnalytics.parseSeasonalityCsv(seasonCsv)
        assertEquals(1, season.size)
        assertEquals("NIFTY", season[0].symbol)
        assertEquals(12, season[0].monthlyAvgReturns.size)
        assertEquals("Nov", season[0].bestMonth)
        assertEquals("Aug", season[0].worstMonth)
        assertEquals(83.33, season[0].winRatePct, 0.2)

        val histSeriesCsv = """
            DATE,SYMBOL,OPEN_INT
            2026-12-10,RELIANCE,1000000
            2026-12-11,RELIANCE,1200000
            2026-12-12,RELIANCE,1500000
            2026-12-13,RELIANCE,2000000
        """.trimIndent()
        val hist = NseEodAnalytics.parseHistoricalOiCsv(histSeriesCsv)
        assertEquals(1, hist.size)
        assertEquals("RELIANCE", hist[0].symbol)
        assertEquals(1_000_000L, hist[0].minOi90d)
        assertEquals(2_000_000L, hist[0].maxOi90d)
        assertEquals(100.0, hist[0].oiPercentile, 0.01)

        val mergedSeason = NseEodAnalytics.mergeAutoDetectedImport(NseEodSnapshot.EMPTY, seasonCsv, "Season").getOrThrow()
        assertEquals(1, mergedSeason.seasonality.size)
        val mergedCal = NseEodAnalytics.mergeAutoDetectedImport(mergedSeason, resultsCsv, "Cal").getOrThrow()
        assertEquals(2, mergedCal.resultCalendar.size)
        val mergedOi = NseEodAnalytics.mergeAutoDetectedImport(mergedCal, histSeriesCsv, "OI").getOrThrow()
        assertEquals(1, mergedOi.historicalOi90d.size)
    }
}
