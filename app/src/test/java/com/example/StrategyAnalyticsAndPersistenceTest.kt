package com.example

import com.example.data.pattern.AutoTradeExecutionLog
import com.example.data.pattern.AutoTradeStatus
import com.example.data.signal.CandleAggregator
import com.example.domain.analysis.AiRenkoConfig
import com.example.domain.analysis.OteFibConfig
import com.example.domain.analysis.PullbackSniperConfig
import com.example.domain.analysis.StrategyBacktesterEngine
import com.example.domain.analysis.StrategyCalibrationConfig
import com.example.domain.chart.Range26Calculator
import com.example.domain.engine.MarketClock
import com.example.domain.model.ExitReason
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.PriceTick
import com.example.domain.model.ProductType
import com.example.domain.model.TradeJournalEntry
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.screens.journal.JournalViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.math.sin

class StrategyAnalyticsAndPersistenceTest {

    private fun buildMultiDayCandles(
        days: Int = 3,
        barsPerDay: Int = 60,
        startPrice: Double = 2400.0
    ): List<Candle> {
        val result = ArrayList<Candle>(days * barsPerDay)
        var price = startPrice
        val startDate = LocalDate.of(2026, 11, 10)
        for (d in 0 until days) {
            val dayStart = startDate.plusDays(d.toLong())
                .atTime(9, 15)
                .atZone(MarketClock.IST_ZONE)
                .toInstant()
            for (i in 0 until barsPerDay) {
                val idx = d * barsPerDay + i
                val wave = sin(idx * 0.35) * 18.0
                val drift = if (idx % 30 < 16) 4.2 else -3.4
                val open = price
                val close = (open + drift + wave * 0.45).coerceAtLeast(100.0)
                val high = maxOf(open, close) + 6.5
                val low = (minOf(open, close) - 6.5).coerceAtLeast(50.0)
                result += Candle(
                    timestamp = dayStart.plusSeconds(i * 300L),
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = 120_000.0 + (i % 5) * 15_000.0
                )
                price = close
            }
        }
        return result
    }

    @Test
    fun strategyBacktester_computesMultiDaySessionsAndSlippageSensitivity() {
        val candles = buildMultiDayCandles(days = 4, barsPerDay = 65)
        val calibration = StrategyCalibrationConfig(
            renkoConfig = AiRenkoConfig(
                brickSizeMultiplier = 0.60,
                atrSensitivity = 2.0,
                atrPeriod = 14,
                adaptiveMode = true
            ),
            sniperConfig = PullbackSniperConfig(
                minConfidenceScore = 52,
                bandToleranceMultiplier = 1.4
            ),
            oteFibConfig = OteFibConfig(
                lookbackDays = 5
            )
        )

        val snap = StrategyBacktesterEngine.run(
            symbol = "RELIANCE",
            timeframe = Timeframe.M5,
            candles = candles,
            instrumentType = InstrumentType.STOCK,
            calibration = calibration
        )

        assertTrue("Expected combined trades across multi-day window", snap.combinedTrades > 0)
        assertTrue("Expected multiple daily sessions", snap.dailySessions.size >= 2)
        // Daily sessions are sorted newest-first
        for (i in 0 until snap.dailySessions.size - 1) {
            assertTrue(snap.dailySessions[i].dateKey > snap.dailySessions[i + 1].dateKey)
        }

        // Slippage matrix must cover 0, 5, 15, 30 bps in ascending order
        assertEquals(listOf(0, 5, 15, 30), snap.slippageSensitivity.map { it.slippageBps })
        val zeroBps = snap.slippageSensitivity[0]
        val thirtyBps = snap.slippageSensitivity[3]
        assertEquals(snap.combinedTrades, zeroBps.totalTrades)
        assertTrue(
            "Higher slippage (30 bps=${thirtyBps.netReturnPercent}) must not outperform 0 bps (${zeroBps.netReturnPercent})",
            thirtyBps.netReturnPercent <= zeroBps.netReturnPercent
        )
        assertTrue(
            "Win rate at 30 bps (${thirtyBps.winRatePercent}) must not exceed 0 bps (${zeroBps.winRatePercent})",
            thirtyBps.winRatePercent <= zeroBps.winRatePercent + 1e-6
        )
    }

    @Test
    fun journalViewModel_buildCumulativeEquityCurveSortsChronologicallyAndAccumulates() {
        assertTrue(JournalViewModel.buildCumulativeEquityCurve(emptyList()).isEmpty())

        val day1 = LocalDate.of(2026, 11, 20).atTime(10, 0).atZone(MarketClock.IST_ZONE).toInstant().toEpochMilli()
        val day2 = LocalDate.of(2026, 11, 21).atTime(11, 30).atZone(MarketClock.IST_ZONE).toInstant().toEpochMilli()
        val day3 = LocalDate.of(2026, 11, 22).atTime(14, 15).atZone(MarketClock.IST_ZONE).toInstant().toEpochMilli()

        // Intentionally provide entries out of chronological order
        val entries = listOf(
            sampleTrade("t2", "NIFTY", BigDecimal("-650.00"), day2),
            sampleTrade("t3", "BANKNIFTY", BigDecimal("2150.00"), day3),
            sampleTrade("t1", "RELIANCE", BigDecimal("1200.00"), day1)
        )

        val curve = JournalViewModel.buildCumulativeEquityCurve(entries)
        assertEquals(3, curve.size)

        assertEquals(1, curve[0].index)
        assertEquals("RELIANCE", curve[0].symbol)
        assertEquals(0, curve[0].cumulativeNetPnl.compareTo(BigDecimal("1200.00")))

        assertEquals(2, curve[1].index)
        assertEquals("NIFTY", curve[1].symbol)
        assertEquals(0, curve[1].cumulativeNetPnl.compareTo(BigDecimal("550.00")))

        assertEquals(3, curve[2].index)
        assertEquals("BANKNIFTY", curve[2].symbol)
        assertEquals(0, curve[2].cumulativeNetPnl.compareTo(BigDecimal("2700.00")))
    }

    @Test
    fun range26Calculator_computesExactDivisorTargetsAndSelectsImpulseAnchor() {
        val t0 = Instant.parse("2026-11-20T04:00:00Z")
        val flatCandle = Candle(t0, open = 100.0, high = 100.0, low = 100.0, close = 100.0, volume = 100.0)
        assertNull(Range26Calculator.calculateForCandle(flatCandle, 0))

        // Range = 26.0 -> step26 = 10.0
        val anchor = Candle(t0, open = 100.0, high = 126.0, low = 100.0, close = 124.0, volume = 50_000.0)
        val exact = Range26Calculator.calculateForCandle(anchor, index = 4)
        assertNotNull(exact)
        requireNotNull(exact)
        assertEquals(26.0, exact.anchorRange, 1e-6)
        assertEquals(10.0, exact.step26, 1e-6)
        assertEquals(113.0, exact.midPivot, 1e-6)
        assertEquals(136.0, exact.bullLevel1, 1e-6)
        assertEquals(146.0, exact.bullLevel2, 1e-6)
        assertEquals(152.0, exact.bullLevel26, 1e-6) // high + 26.0
        assertEquals(90.0, exact.bearLevel1, 1e-6)
        assertEquals(80.0, exact.bearLevel2, 1e-6)
        assertEquals(74.0, exact.bearLevel26, 1e-6) // low - 26.0
        assertTrue(exact.isBullishAnchor)

        // Insufficient bars returns null
        assertNull(Range26Calculator.computeLatest(listOf(anchor, flatCandle)))

        val bars = (0 until 12).map { i ->
            if (i == 9) {
                Candle(t0.plusSeconds(i * 300L), 100.0, 126.0, 100.0, 125.0, 150_000.0)
            } else {
                Candle(t0.plusSeconds(i * 300L), 100.0, 102.0, 99.0, 101.0, 20_000.0)
            }
        }
        val detected = Range26Calculator.computeLatest(bars, lookbackBars = 12)
        assertNotNull(detected)
        assertEquals(9, detected!!.anchorIndex)
    }

    @Test
    fun candleAggregator_withoutDaoAggregatesTicksAndRollsCompletedBarsSafely() {
        val aggregator = CandleAggregator()
        aggregator.registerSegment("BTCUSDT", MarketSegment.CRYPTO)
        val baseMillis = Instant.parse("2026-11-20T05:00:00Z").toEpochMilli()

        val firstEvents = aggregator.onTick(
            PriceTick(
                symbol = "BTCUSDT",
                ltp = BigDecimal("91000.00"),
                timestampMillis = baseMillis + 1_000L,
                tradeQuantity = 1.5,
                buyerInitiated = true
            )
        )
        assertTrue("First tick should open forming bars without completed events", firstEvents.isEmpty())

        // Tick 2 minutes later crosses both M1 and S15/S30/S5 buckets cleanly without throwing
        val rolloverEvents = aggregator.onTick(
            PriceTick(
                symbol = "BTCUSDT",
                ltp = BigDecimal("91250.00"),
                timestampMillis = baseMillis + 125_000L,
                tradeQuantity = 2.0,
                buyerInitiated = true
            )
        )
        assertTrue(
            "Expected M1 completed candle event on 2-minute jump",
            rolloverEvents.any { it.timeframe == Timeframe.M1 && it.symbol == "BTCUSDT" }
        )
        val m1Candles = aggregator.getCandles("BTCUSDT", includeInProgress = true)[Timeframe.M1].orEmpty()
        assertEquals(2, m1Candles.size)
        assertEquals(91000.0, m1Candles.first().close, 1e-4)
        assertEquals(91250.0, m1Candles.last().close, 1e-4)
    }

    @Test
    fun autoTradeExecutionLog_preservesSlippageAndStatusLabels() {
        val log = AutoTradeExecutionLog(
            id = "log-1",
            timestampMillis = 1_700_000_000_000L,
            symbol = "NIFTY",
            direction = "BUY",
            quantity = 75,
            triggerPrice = 24250.0,
            slippageBps = 4.2,
            status = AutoTradeStatus.EXECUTED,
            reason = "Filled",
            strategyTag = "AUTO_OTE_FIB"
        )
        assertEquals("FILLED", log.status.label)
        assertEquals(4.2, log.slippageBps, 1e-6)
        assertEquals("SKIPPED", AutoTradeStatus.SKIPPED.label)
        assertEquals("BLOCKED", AutoTradeStatus.BLOCKED.label)
    }

    private fun sampleTrade(
        id: String,
        symbol: String,
        netPnl: BigDecimal,
        closedAtMillis: Long
    ): TradeJournalEntry = TradeJournalEntry(
        id = id,
        symbol = symbol,
        segment = MarketSegment.NSE,
        instrumentType = InstrumentType.STOCK,
        side = OrderSide.BUY,
        productType = ProductType.INTRADAY,
        quantity = 10,
        entryPrice = BigDecimal("1000.00"),
        exitPrice = BigDecimal("1010.00"),
        grossPnl = netPnl,
        charges = BigDecimal.ZERO,
        netPnl = netPnl,
        exitReason = ExitReason.MANUAL_EXIT,
        notes = "",
        openedAtMillis = closedAtMillis - 300_000L,
        closedAtMillis = closedAtMillis,
        lotSize = 1
    )
}
