package com.example

import com.example.domain.analysis.MmcFrameworkEngine
import com.example.domain.analysis.MmcTradingMode
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalStopManager
import com.example.domain.signal.Timeframe
import com.example.domain.zonex.ZonexAssetScope
import com.example.domain.zonex.ZonexBacktestMode
import com.example.domain.zonex.ZonexCategory
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexFeatureDirectory
import com.example.domain.zonex.ZonexLevel
import com.example.domain.zonex.ZonexMatchDirection
import com.example.domain.zonex.ZonexMultiAssetEngine
import com.example.domain.zonex.ZonexPatternResult
import com.example.domain.zonex.ZonexRangeTier
import com.example.domain.zonex.ZonexScannerCatalog
import com.example.domain.zonex.ZonexStudyGuideCatalog
import com.example.domain.zonex.ZonexTimeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ZonexEngineTest {

    private val istZone = ZoneId.of("Asia/Kolkata")

    @Test
    fun catalogHas77UniqueScannersWithExpectedBreakdown() {
        val all = ZonexScannerCatalog.allScanners
        assertEquals(77, all.size)
        assertEquals(77, all.map { it.id }.toSet().size)
        assertEquals(10, all.count { it.level == ZonexLevel.BASIC })
        assertEquals(67, all.count { it.level == ZonexLevel.ADVANCED })

        assertEquals(23, all.count { it.primaryCategory == ZonexCategory.PRICE_ACTION })
        assertEquals(18, all.count { it.primaryCategory == ZonexCategory.INDICATOR })
        assertEquals(16, all.count { it.primaryCategory == ZonexCategory.CHART_PATTERN })
        assertEquals(16, all.count { it.primaryCategory == ZonexCategory.SMC })
        assertEquals(4, all.count { it.primaryCategory == ZonexCategory.INTRADAY_SPECIAL })
        // #77 is tagged in both INTRADAY_SPECIAL and SMC
        assertEquals(17, ZonexScannerCatalog.countFor(ZonexCategory.SMC))
        assertEquals(4, ZonexScannerCatalog.countFor(ZonexCategory.INTRADAY_SPECIAL))
    }

    @Test
    fun featureDirectoryHas27Features() {
        val features = ZonexFeatureDirectory.allFeatures
        assertEquals(27, features.size)
        assertEquals(27, features.map { it.id }.toSet().size)
    }

    @Test
    fun studyGuideCatalogCoversAll77ScannersWithCorrectedEntries() {
        val all = ZonexStudyGuideCatalog.allGuides
        assertEquals(77, all.size)
        assertEquals((1..77).toSet(), all.map { it.scannerId }.toSet())
        all.forEach { g ->
            assertTrue(g.setupOverview.isNotBlank())
            assertTrue(g.confirmationEn.isNotBlank() && g.confirmationHi.isNotBlank())
            assertTrue(g.referenceBaseEn.isNotBlank() && g.referenceBaseHi.isNotBlank())
            assertTrue(g.postPatternEn.isNotBlank() && g.postPatternHi.isNotBlank())
            assertTrue(g.invalidationsEn.isNotBlank() && g.invalidationsHi.isNotBlank())
        }
        // Verify #7 and #65 have their own dedicated guides instead of duplicated #8/#66 copy
        assertTrue(ZonexStudyGuideCatalog.forScanner(7).setupOverview.contains("Inside Bar"))
        assertTrue(ZonexStudyGuideCatalog.forScanner(65).setupOverview.contains("Discount"))
    }

    @Test
    fun nseIstBucketingAligns25m75mAnd125mTo0915() {
        val sessionDate = LocalDate.of(2026, 12, 15)
        val open = sessionDate.atTime(LocalTime.of(9, 15)).atZone(istZone)
        val oneMinBars = (0 until 375).map { minute ->
            val ts = open.plusMinutes(minute.toLong()).toInstant()
            Candle(ts, 100.0 + minute * 0.01, 101.0 + minute * 0.01, 99.0 + minute * 0.01, 100.5 + minute * 0.01, 1000.0)
        }

        val m25 = ZonexEvaluationEngine.resampleNse(oneMinBars, ZonexTimeframe.M25, closedCandleOnly = false)
        val m75 = ZonexEvaluationEngine.resampleNse(oneMinBars, ZonexTimeframe.M75, closedCandleOnly = false)
        val m125 = ZonexEvaluationEngine.resampleNse(oneMinBars, ZonexTimeframe.M125, closedCandleOnly = false)

        assertEquals(15, m25.size)
        assertEquals(5, m75.size)
        assertEquals(3, m125.size)

        assertEquals(LocalTime.of(9, 15), m75[0].timestamp.atZone(istZone).toLocalTime())
        assertEquals(LocalTime.of(10, 30), m75[1].timestamp.atZone(istZone).toLocalTime())
        assertEquals(LocalTime.of(11, 45), m75[2].timestamp.atZone(istZone).toLocalTime())
        assertEquals(LocalTime.of(13, 0), m75[3].timestamp.atZone(istZone).toLocalTime())
        assertEquals(LocalTime.of(14, 15), m75[4].timestamp.atZone(istZone).toLocalTime())

        assertEquals(LocalTime.of(9, 15), m125[0].timestamp.atZone(istZone).toLocalTime())
        assertEquals(LocalTime.of(11, 20), m125[1].timestamp.atZone(istZone).toLocalTime())
        assertEquals(LocalTime.of(13, 25), m125[2].timestamp.atZone(istZone).toLocalTime())
    }

    @Test
    fun closedCandleGateDropsUnfinishedLastBar() {
        val sessionDate = LocalDate.of(2026, 12, 15)
        val open = sessionDate.atTime(LocalTime.of(9, 15)).atZone(istZone)
        val bars = (0 until 5).map { idx ->
            val ts = open.plusMinutes(idx * 15L).toInstant()
            Candle(ts, 100.0 + idx, 102.0 + idx, 99.0 + idx, 101.0 + idx, 5000.0)
        }
        // Inside the 5th bar (opened 10:15, closes 10:30)
        val midLastBar = open.plusMinutes(4 * 15L + 5L).toInstant().toEpochMilli()
        val gated = ZonexEvaluationEngine.resampleNse(bars, ZonexTimeframe.M15, closedCandleOnly = true, nowMillis = midLastBar)
        assertEquals(4, gated.size)

        // After the 5th bar closes (10:31)
        val afterClose = open.plusMinutes(5 * 15L + 1L).toInstant().toEpochMilli()
        val full = ZonexEvaluationEngine.resampleNse(bars, ZonexTimeframe.M15, closedCandleOnly = true, nowMillis = afterClose)
        assertEquals(5, full.size)
    }

    @Test
    fun csvExportEscapesFormulaInjection() {
        val malicious = ZonexPatternResult(
            id = "1",
            symbol = "=CMD|' /C calc'!A0",
            scannerId = 1,
            scannerName = "+SUM(A1:A2)",
            timeframe = ZonexTimeframe.D1,
            direction = ZonexMatchDirection.BULLISH,
            barIndex = 10,
            timestampMillis = LocalDate.of(2026, 12, 15).atStartOfDay(istZone).toInstant().toEpochMilli(),
            open = 100.0,
            high = 105.0,
            low = 99.0,
            close = 104.0,
            emaValue = 100.0,
            atr14 = 3.0,
            patternHigh = 105.0,
            patternLow = 99.0,
            rangeAtrMultiple = 2.0,
            rangeTier = ZonexRangeTier.STANDARD_YELLOW,
            bodyPct = 66.0,
            oppWickPct = 16.0,
            emaDistAtr = 1.3,
            rvol = 1.8,
            levelDetailsText = "@alert,note",
            matchReasonStrip = "-reason",
            studyNote = "study",
            candles = emptyList()
        )
        val csv = ZonexEvaluationEngine.exportResultsCsv(listOf(malicious))
        assertTrue(csv.contains("'=CMD"))
        assertTrue(csv.contains("'+SUM(A1:A2)"))
        assertTrue(csv.contains("'@alert,note"))
        assertTrue(csv.contains("'-reason"))
    }

    @Test
    fun backtestOnSyntheticTrendProducesValidRates() {
        val start = LocalDate.of(2026, 1, 1).atStartOfDay(istZone)
        val bars = (0 until 120).map { i ->
            val base = 100.0 + i * 1.15
            val wave = if (i % 7 == 0) -0.8 else 1.4
            val o = base - 0.5
            val c = base + wave
            val h = maxOf(o, c) + 0.6
            val l = minOf(o, c) - 0.4
            Candle(start.plusDays(i.toLong()).toInstant(), o, h, l, c, 100_000.0 + (i % 5) * 20_000.0)
        }
        val scanner = ZonexScannerCatalog.byId(1)
        val summary = ZonexEvaluationEngine.runBacktest(
            candlesBySymbol = mapOf("TESTEQ" to bars),
            scanner = scanner,
            timeframe = ZonexTimeframe.D1,
            rules = scanner.relaxedRules,
            mode = ZonexBacktestMode.STEP_EXTENSION_R,
            lookbackCandles = 100,
            closedCandleOnly = false
        )
        assertTrue(summary.hit1xRatePct in 0.0..100.0)
        assertTrue(summary.hit2xRatePct in 0.0..100.0)
        assertTrue(summary.brokenRatePct in 0.0..100.0)
        assertEquals(summary.rows.size, summary.totalSignals)
    }

    @Test
    fun multiAssetScopesCoverNseBseIndexStocksOptionsFuturesMcxCryptoForexUs() {
        fun sample(symbol: String, segment: MarketSegment, type: InstrumentType, name: String = symbol) = Instrument(
            symbol = symbol,
            displayName = name,
            segment = segment,
            type = type,
            lotSize = 1,
            tickSize = BigDecimal("0.05"),
            ltp = BigDecimal("100.00"),
            previousClose = BigDecimal("99.00"),
            dayHigh = BigDecimal("101.00"),
            dayLow = BigDecimal("98.50"),
            volume = 1000L
        )

        assertTrue(ZonexAssetScope.INDEX in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("NIFTY", MarketSegment.NSE, InstrumentType.STOCK, "NIFTY 50 Index")))
        assertTrue(ZonexAssetScope.BSE in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("SENSEX", MarketSegment.BSE, InstrumentType.STOCK, "BSE SENSEX")))
        assertTrue(ZonexAssetScope.INDEX in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("SENSEX", MarketSegment.BSE, InstrumentType.STOCK, "BSE SENSEX")))
        assertTrue(ZonexAssetScope.STOCKS in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("RELIANCE", MarketSegment.NSE, InstrumentType.STOCK)))
        assertTrue(ZonexAssetScope.OPTIONS in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("NIFTY24500CE", MarketSegment.NSE, InstrumentType.OPTIONS)))
        assertTrue(ZonexAssetScope.FUTURES in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("BANKNIFTYFUT", MarketSegment.NSE, InstrumentType.FUTURES)))
        assertTrue(ZonexAssetScope.MCX in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("CRUDEOIL", MarketSegment.MCX, InstrumentType.FUTURES)))
        assertTrue(ZonexAssetScope.CRYPTO in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("BTCUSDT", MarketSegment.CRYPTO, InstrumentType.STOCK)))
        assertTrue(ZonexAssetScope.FOREX in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("EURUSD", MarketSegment.FOREX, InstrumentType.STOCK)))
        assertTrue(ZonexAssetScope.US in ZonexMultiAssetEngine.classifyInstrumentScopes(sample("AAPL", MarketSegment.US_STOCK, InstrumentType.STOCK)))
    }

    @Test
    fun cryptoAndForexResamplingUses24x7EpochBuckets() {
        // 02:00 UTC (07:30 IST — outside NSE 09:15 session)
        val base = Instant.parse("2026-12-15T02:00:00Z")
        val fiveMinBars = (0 until 12).map { i ->
            Candle(base.plusSeconds(i * 300L), 90000.0 + i, 90050.0 + i, 89980.0 + i, 90020.0 + i, 100.0)
        }
        val crypto15 = ZonexMultiAssetEngine.resampleForMarket(
            source = fiveMinBars,
            targetTf = ZonexTimeframe.M15,
            segment = MarketSegment.CRYPTO,
            closedCandleOnly = false
        )
        assertEquals(4, crypto15.size)
        val forex30 = ZonexMultiAssetEngine.resampleForMarket(
            source = fiveMinBars,
            targetTf = ZonexTimeframe.M25,
            segment = MarketSegment.FOREX,
            closedCandleOnly = false
        )
        assertTrue(forex30.isNotEmpty())
    }

    @Test
    fun analyzeForChartGeneratesEntrySlTargetsAndDistinctTimestamps() {
        val base = Instant.parse("2026-12-15T03:45:00Z") // 09:15 IST
        val bars = (0 until 40).map { i ->
            val p = 1000.0 + i * 2.5 + if (i % 4 == 0) -3.0 else 4.0
            Candle(base.plusSeconds(i * 300L), p - 2.0, p + 5.0, p - 4.0, p + 3.0, 2500.0 + i * 50.0)
        }
        val snap = ZonexMultiAssetEngine.analyzeForChart(
            symbol = "BTCUSDT",
            candles = bars,
            timeframe = Timeframe.M5,
            segment = MarketSegment.CRYPTO
        )
        assertTrue(snap.hasData)
        val tp = snap.tradePlan!!
        assertEquals("$", tp.currencySymbol)
        assertTrue(tp.validTillIst.isNotBlank() && tp.validTillIst != "—")
        if (tp.isLong) {
            assertTrue(tp.origSl < tp.entryPrice)
            assertTrue(tp.entryPrice < tp.t1 && tp.t1 < tp.t2 && tp.t2 < tp.t3)
        } else {
            assertTrue(tp.origSl > tp.entryPrice)
            assertTrue(tp.entryPrice > tp.t1 && tp.t1 > tp.t2 && tp.t2 > tp.t3)
        }
        if (tp.triggeredIst != null && tp.closedIst != null) {
            assertNotEquals(tp.triggeredIst, tp.closedIst)
        }
    }

    @Test
    fun formatTimingLineDeduplicatesSameBarTimestampsAndIncludesValidTill() {
        val t = Instant.parse("2026-12-15T04:40:17Z").toEpochMilli() // 10:10:17 IST
        val armed = Instant.parse("2026-12-15T04:00:00Z").toEpochMilli() // 09:30:00 IST
        val closedLine = SignalStopManager.formatTimingLine(
            armedAtMillis = armed,
            triggeredAtMillis = t,
            breakEvenAtMillis = t,
            closedAtMillis = t,
            validTillText = "15:15 IST",
            nowMillis = t
        )
        assertTrue(closedLine.contains("SL to cost (at fill)"))
        assertTrue(closedLine.contains("Closed same bar"))
        assertEquals(1, Regex("10:10:17 IST").findAll(closedLine).count())

        val openLine = SignalStopManager.formatTimingLine(
            armedAtMillis = armed,
            triggeredAtMillis = t,
            breakEvenAtMillis = null,
            closedAtMillis = null,
            validTillText = "15:15 IST",
            nowMillis = t
        )
        assertTrue(openLine.contains("Valid till 15:15 IST"))
    }

    @Test
    fun mmcBuildTradePlanNeverClosesOnEntryBar() {
        val base = Instant.parse("2026-12-15T03:45:00Z")
        val bars = (0 until 35).map { i ->
            val p = 500.0 + if (i == 30) 20.0 else i * 0.6
            val high = if (i == 30) p + 35.0 else p + 3.0
            val low = if (i == 30) p - 35.0 else p - 3.0
            Candle(base.plusSeconds(i * 300L), p, high, low, p + 1.0, 5000.0)
        }
        val snap = MmcFrameworkEngine.analyzeForChart(
            candles = bars,
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            symbol = "NIFTY",
            mode = MmcTradingMode.SCALP_5M
        )
        val tp = snap.tradePlan
        if (tp != null && tp.triggeredIst != null && tp.closedIst != null) {
            assertNotEquals(tp.triggeredIst, tp.closedIst)
        }
    }
}
