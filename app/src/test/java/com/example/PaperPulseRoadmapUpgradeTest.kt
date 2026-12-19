package com.example

import com.example.data.alerts.AlertTriggerKind
import com.example.data.alerts.PriceAlertRepository
import com.example.domain.analysis.BacktestExitReason
import com.example.domain.analysis.BacktestTrade
import com.example.domain.analysis.StrategyBacktesterEngine
import com.example.domain.chart.ChartDragHelper
import com.example.domain.chart.ChartDraggableTarget
import com.example.domain.chart.DraggableLineKind
import com.example.domain.model.ChallengeBookConfig
import com.example.domain.model.ChallengeBookEvaluator
import com.example.domain.model.CustomSquareOffConfig
import com.example.domain.model.ExitReason
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.PaperBook
import com.example.domain.model.Position
import com.example.domain.model.ProductType
import com.example.domain.model.TradeJournalEntry
import com.example.domain.model.TrailMode
import com.example.domain.model.ValidityType
import com.example.domain.options.OptionLegInstrumentType
import com.example.domain.options.PortfolioGreeksCalculator
import com.example.domain.options.StrategyLeg
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.strategy.AutoPaperTradeConfig
import com.example.domain.strategy.AutoTradeSessionWindow
import com.example.widget.WidgetSnapshotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class PaperPulseRoadmapUpgradeTest {

    private fun journalEntry(
        id: String,
        segment: MarketSegment = MarketSegment.NSE,
        netPnl: String,
        closedAtMillis: Long = 1_700_000_000_000L
    ): TradeJournalEntry = TradeJournalEntry(
        id = id,
        symbol = if (segment.isUsdDenominated) "BTCUSDT" else "NIFTY 50",
        segment = segment,
        instrumentType = InstrumentType.STOCK,
        side = OrderSide.BUY,
        productType = ProductType.INTRADAY,
        quantity = 10,
        entryPrice = BigDecimal("100.00"),
        exitPrice = BigDecimal("110.00"),
        grossPnl = BigDecimal(netPnl),
        charges = BigDecimal.ZERO,
        netPnl = BigDecimal(netPnl),
        exitReason = ExitReason.MANUAL_EXIT,
        notes = "",
        openedAtMillis = closedAtMillis - 60_000L,
        closedAtMillis = closedAtMillis,
        bookId = PaperBook.CHALLENGE.id
    )

    private fun samplePosition(
        id: String = "pos_1",
        symbol: String = "RELIANCE",
        segment: MarketSegment = MarketSegment.NSE,
        side: OrderSide = OrderSide.BUY,
        qty: Int = 10,
        entry: String = "2500.00",
        sl: String? = "2480.00",
        target: String? = "2540.00"
    ): Position = Position(
        id = id,
        symbol = symbol,
        displayName = symbol,
        segment = segment,
        instrumentType = InstrumentType.STOCK,
        side = side,
        productType = ProductType.INTRADAY,
        quantity = qty,
        averageEntryPrice = BigDecimal(entry),
        activeSlPrice = sl?.let(::BigDecimal),
        activeTargetPrice = target?.let(::BigDecimal),
        slOrderId = "sl_1",
        targetOrderId = "tgt_1",
        ocoGroupId = "oco_1",
        isTslEnabled = false,
        tslTrailMode = TrailMode.ABSOLUTE,
        tslTrailValue = BigDecimal.ZERO,
        tslBestPrice = BigDecimal(entry),
        isTrailingTargetEnabled = false,
        trailingTargetTrailMode = TrailMode.ABSOLUTE,
        trailingTargetTrailValue = BigDecimal.ZERO,
        trailingTargetActivated = false,
        trailingTargetPeakPrice = null,
        trailingTargetExitTrigger = null,
        validityType = ValidityType.DAY,
        gttDays = 1,
        expiresAtMillis = Long.MAX_VALUE,
        openedAtMillis = 1_700_000_000_000L,
        updatedAtMillis = 1_700_000_000_000L,
        bookId = PaperBook.SCALPING.id
    )

    @Test
    fun challengeBookEvaluator_detectsTargetPassedAndMaxDrawdownBreached() {
        val cfg = ChallengeBookConfig(
            targetProfitPercent = 8.0,
            maxDrawdownPercent = 4.0,
            startingCapitalInr = 100_000.0,
            startingCapitalUsd = 5_000.0
        )

        val passed = ChallengeBookEvaluator.evaluate(
            config = cfg,
            challengeEntries = listOf(
                journalEntry("t1", netPnl = "5000.00", closedAtMillis = 1_000L),
                journalEntry("t2", netPnl = "3500.00", closedAtMillis = 2_000L)
            ),
            openChallengeUnrealisedInr = BigDecimal.ZERO,
            openChallengeUnrealisedUsd = BigDecimal.ZERO
        )
        assertTrue(passed.passed)
        assertFalse(passed.breached)
        assertEquals("TARGET PASSED", passed.statusLabel)
        assertEquals(8.5, passed.totalReturnPercent, 0.01)

        val breached = ChallengeBookEvaluator.evaluate(
            config = cfg,
            challengeEntries = listOf(
                journalEntry("t1", netPnl = "5000.00", closedAtMillis = 1_000L),
                journalEntry("t2", netPnl = "-4500.00", closedAtMillis = 2_000L)
            ),
            openChallengeUnrealisedInr = BigDecimal.ZERO,
            openChallengeUnrealisedUsd = BigDecimal.ZERO
        )
        assertTrue(breached.breached)
        assertFalse(breached.passed)
        assertEquals("MAX DD BREACHED", breached.statusLabel)
        assertTrue(breached.maxDrawdownPercent >= 4.0)
    }

    @Test
    fun customSquareOffConfig_sanitizesIstEnvelopes() {
        val tooEarly = CustomSquareOffConfig(
            enabled = true,
            indiaEqHourIst = 9,
            indiaEqMinuteIst = 5,
            indiaOptionsHourIst = 9,
            indiaOptionsMinuteIst = 10
        ).sanitized()
        assertEquals(9, tooEarly.indiaEqHourIst)
        assertEquals(20, tooEarly.indiaEqMinuteIst)
        assertEquals(9, tooEarly.indiaOptionsHourIst)
        assertEquals(20, tooEarly.indiaOptionsMinuteIst)

        val tooLate = CustomSquareOffConfig(
            enabled = true,
            indiaEqHourIst = 15,
            indiaEqMinuteIst = 55,
            indiaOptionsHourIst = 15,
            indiaOptionsMinuteIst = 58
        ).sanitized()
        assertEquals(15, tooLate.indiaEqHourIst)
        assertEquals(29, tooLate.indiaEqMinuteIst)
        assertEquals(15, tooLate.indiaOptionsHourIst)
        assertEquals(44, tooLate.indiaOptionsMinuteIst)
    }

    @Test
    fun priceAlertRepository_indicatorCrossDetectionWorks() {
        assertTrue(
            PriceAlertRepository.isIndicatorCrossMet(
                kind = AlertTriggerKind.EMA11_CROSS_ABOVE,
                prevClose = 99.5,
                currClose = 100.5,
                prevIndicator = 100.0,
                currIndicator = 100.1
            )
        )
        assertFalse(
            PriceAlertRepository.isIndicatorCrossMet(
                kind = AlertTriggerKind.EMA11_CROSS_ABOVE,
                prevClose = 101.0,
                currClose = 102.0,
                prevIndicator = 100.0,
                currIndicator = 100.5
            )
        )
        assertTrue(
            PriceAlertRepository.isIndicatorCrossMet(
                kind = AlertTriggerKind.VWAP_CROSS_BELOW,
                prevClose = 200.5,
                currClose = 199.0,
                prevIndicator = 200.0,
                currIndicator = 199.8
            )
        )
        assertFalse(
            PriceAlertRepository.isIndicatorCrossMet(
                kind = AlertTriggerKind.VWAP_CROSS_ABOVE,
                prevClose = 200.0,
                currClose = 201.0,
                prevIndicator = null,
                currIndicator = 200.2
            )
        )
        assertFalse(
            PriceAlertRepository.isIndicatorCrossMet(
                kind = AlertTriggerKind.PRICE,
                prevClose = 99.0,
                currClose = 101.0,
                prevIndicator = 100.0,
                currIndicator = 100.0
            )
        )
    }

    @Test
    fun chartDragHelper_snapsTicksAndComputesProjectedReadout() {
        assertEquals(100.25, ChartDragHelper.snapPriceToTick(100.23, 0.05), 0.0001)
        assertEquals(250.50, ChartDragHelper.snapPriceToTick(250.42, 0.25), 0.0001)

        val buyPos = samplePosition(side = OrderSide.BUY, qty = 10, entry = "2500.00", sl = "2480.00", target = "2540.00")
        val targetDrag = ChartDraggableTarget(
            id = "pos_target",
            kind = DraggableLineKind.POS_TARGET,
            price = 2540.0,
            label = "Target",
            colorHex = "#22C55E"
        )
        val readout = ChartDragHelper.computeProjectedReadout(
            target = targetDrag,
            rawNewPrice = 2560.03,
            position = buyPos,
            segment = MarketSegment.NSE,
            tickSize = 0.05
        )
        assertEquals(2560.05, readout.newPrice, 0.001)
        assertEquals("+₹600.50", readout.pnlText)
        assertEquals("1:3.0R", readout.rrText)

        val sellPos = samplePosition(side = OrderSide.SELL, qty = 5, entry = "1000.00", sl = "1020.00", target = "960.00")
        val slDrag = ChartDraggableTarget(
            id = "pos_sl",
            kind = DraggableLineKind.POS_SL,
            price = 1020.0,
            label = "SL",
            colorHex = "#EF4444"
        )
        val sellReadout = ChartDragHelper.computeProjectedReadout(
            target = slDrag,
            rawNewPrice = 1010.0,
            position = sellPos,
            segment = MarketSegment.NSE,
            tickSize = 0.05
        )
        assertTrue(sellReadout.pnlText!!.startsWith("-"))
        assertEquals("1:4.0R", sellReadout.rrText)
    }

    @Test
    fun portfolioGreeksCalculator_computesBullCallSpreadAndFuturesExposure() {
        val legs = listOf(
            StrategyLeg(
                id = "leg_1",
                underlying = "NIFTY 50",
                side = OrderSide.BUY,
                instrumentType = OptionLegInstrumentType.CE,
                strikePrice = BigDecimal("24000"),
                expiry = "26DEC2026",
                lots = 1,
                lotSize = 50,
                entryPrice = BigDecimal("180.00")
            ),
            StrategyLeg(
                id = "leg_2",
                underlying = "NIFTY 50",
                side = OrderSide.SELL,
                instrumentType = OptionLegInstrumentType.CE,
                strikePrice = BigDecimal("24200"),
                expiry = "26DEC2026",
                lots = 1,
                lotSize = 50,
                entryPrice = BigDecimal("95.00")
            ),
            StrategyLeg(
                id = "leg_3",
                underlying = "NIFTY 50",
                side = OrderSide.BUY,
                instrumentType = OptionLegInstrumentType.FUT,
                strikePrice = BigDecimal("24050"),
                expiry = "26DEC2026",
                lots = 1,
                lotSize = 25,
                entryPrice = BigDecimal("24050.00")
            )
        )

        val summary = PortfolioGreeksCalculator.computeForStrategyLegs(
            legs = legs,
            spotPrice = BigDecimal("24000.00")
        )
        assertEquals(2, summary.optionLegCount)
        assertEquals(1, summary.futuresLegCount)
        assertTrue(summary.hasExposure)
        // Bull call spread (long ATM - short OTM) has positive delta, plus +25 from long FUT
        assertTrue(summary.netDelta > 25.0)
    }

    @Test
    fun strategyBacktesterEngine_walkForwardAndMonteCarloAreDeterministic() {
        val trades = (0 until 12).map { i ->
            val pnl = when {
                i % 3 == 0 -> -1.1
                else -> 2.4
            }
            BacktestTrade(
                id = "bt_$i",
                strategy = SignalStrategy.OTE_FIB_ENGULFING,
                direction = SignalDirection.LONG,
                entryIndex = i * 8,
                exitIndex = i * 8 + 4,
                entryTimeMillis = 1_700_000_000_000L + i * 600_000L,
                exitTimeMillis = 1_700_000_300_000L + i * 600_000L,
                entryPrice = 100.0,
                exitPrice = 100.0 + pnl,
                pnlPercent = pnl,
                rMultiple = pnl,
                exitReason = if (pnl > 0) BacktestExitReason.TARGET_1 else BacktestExitReason.STOP_LOSS,
                convictionLabel = "High"
            )
        }

        val wf = StrategyBacktesterEngine.computeWalkForwardSplit(
            totalBars = 100,
            allTrades = trades
        )
        assertEquals(70, wf.inSampleBars)
        assertEquals(30, wf.outOfSampleBars)
        assertEquals(9, wf.inSampleTrades) // entryIndex 0,8,16,24,32,40,48,56,64 < 70
        assertEquals(3, wf.outOfSampleTrades) // entryIndex 72,80,88 >= 70
        assertEquals("ROBUST", wf.verdictLabel)

        val mc1 = StrategyBacktesterEngine.computeMonteCarloRobustness(trades, simulations = 500)
        val mc2 = StrategyBacktesterEngine.computeMonteCarloRobustness(trades, simulations = 500)
        assertNotNull(mc1)
        assertNotNull(mc2)
        assertEquals(mc1!!.medianReturnPercent, mc2!!.medianReturnPercent, 0.0001)
        assertEquals(mc1.p95MaxDrawdownPercent, mc2.p95MaxDrawdownPercent, 0.0001)
        assertTrue(mc1.p95MaxDrawdownPercent >= mc1.medianMaxDrawdownPercent)
        assertTrue(mc1.worstMaxDrawdownPercent >= mc1.p95MaxDrawdownPercent)
        assertTrue(mc1.probabilityOfProfitPercent > 50.0)

        assertNull(StrategyBacktesterEngine.computeMonteCarloRobustness(trades.take(2), simulations = 500))
    }

    @Test
    fun widgetSnapshotStore_aggregatesInrUsdPnlAndTopThreeTickers() {
        val instruments = listOf(
            Instrument(
                symbol = "TCS",
                displayName = "TCS",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("4020.00"),
                previousClose = BigDecimal("4000.00"),
                dayHigh = BigDecimal("4030.00"),
                dayLow = BigDecimal("3990.00"),
                volume = 1_000L
            ),
            Instrument(
                symbol = "RELIANCE",
                displayName = "Reliance",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("2550.00"),
                previousClose = BigDecimal("2500.00"),
                dayHigh = BigDecimal("2560.00"),
                dayLow = BigDecimal("2490.00"),
                volume = 2_000L
            ),
            Instrument(
                symbol = "BTCUSDT",
                displayName = "Bitcoin",
                segment = MarketSegment.CRYPTO,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.01"),
                ltp = BigDecimal("92000.00"),
                previousClose = BigDecimal("90000.00"),
                dayHigh = BigDecimal("92500.00"),
                dayLow = BigDecimal("89500.00"),
                volume = 5_000L
            ),
            Instrument(
                symbol = "INFY",
                displayName = "Infosys",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("1805.00"),
                previousClose = BigDecimal("1800.00"),
                dayHigh = BigDecimal("1810.00"),
                dayLow = BigDecimal("1795.00"),
                volume = 1_500L
            )
        )
        val positions = listOf(
            samplePosition(
                id = "p_inr",
                symbol = "RELIANCE",
                segment = MarketSegment.NSE,
                side = OrderSide.BUY,
                qty = 10,
                entry = "2500.00"
            ),
            samplePosition(
                id = "p_usd",
                symbol = "BTCUSDT",
                segment = MarketSegment.CRYPTO,
                side = OrderSide.BUY,
                qty = 1,
                entry = "90000.00"
            )
        )

        val snap = WidgetSnapshotStore.computeSnapshot(
            activeBook = PaperBook.SCALPING,
            positions = positions,
            instruments = instruments,
            nowMillis = 1_700_000_000_000L
        )
        assertEquals("Scalp", snap.activeBookLabel)
        assertEquals(2, snap.openPositionsCount)
        assertTrue(snap.inrPositive)
        assertTrue(snap.usdPositive)
        assertEquals("+₹500.00", snap.inrNetPnlText)
        assertEquals("+$2,000.00", snap.usdNetPnlText)
        assertEquals(3, snap.tickers.size)
        // Open positions (BTCUSDT, RELIANCE) appear ahead of non-position tickers
        assertTrue(setOf("BTCUSDT", "RELIANCE").all { sym -> snap.tickers.any { it.symbol == sym } })
    }

    @Test
    fun autoPaperTradeConfig_sanitizesBoundsAndValidatesBook() {
        val raw = AutoPaperTradeConfig(
            enabled = true,
            minConfidenceScore = 10,
            maxConcurrentAutoTrades = 99,
            riskPerTradePercent = 20.0,
            allowedPatterns = emptySet(),
            targetBookId = "UNKNOWN_BOOK",
            maxAutoTradesPerDay = 99,
            perSymbolCooldownMinutes = -5,
            sessionWindow = AutoTradeSessionWindow.OPENING_DRIVE,
            dryRunOnly = true
        ).sanitized()

        assertEquals(50, raw.minConfidenceScore)
        assertEquals(10, raw.maxConcurrentAutoTrades)
        assertEquals(5.0, raw.riskPerTradePercent, 0.001)
        assertEquals(AutoPaperTradeConfig.DEFAULT_PATTERNS, raw.allowedPatterns)
        assertEquals(PaperBook.MAIN.id, raw.targetBookId)
        assertEquals(25, raw.maxAutoTradesPerDay)
        assertEquals(0, raw.perSymbolCooldownMinutes)
        assertEquals(AutoTradeSessionWindow.OPENING_DRIVE, raw.sessionWindow)
        assertTrue(raw.dryRunOnly)
    }
}
