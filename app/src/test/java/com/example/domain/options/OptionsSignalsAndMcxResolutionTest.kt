package com.example.domain.options

import com.example.data.feed.PublicMarketQuotePoller
import com.example.data.local.SeedData
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.score.CompositeScore
import com.example.domain.signal.Candle
import com.example.domain.signal.CompositeSignalEngine
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.Timeframe
import com.example.domain.signal.evaluators.StockOptionsMomentumEvaluator
import com.example.ui.components.resolveLiveInstrument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class OptionsSignalsAndMcxResolutionTest {

    @Test
    fun `resolveLiveInstrument resolves MCX NATURALGAS CRUDEOIL GOLD SILVER COPPER ZINC aliases and dynamic futures`() {
        val quotes = listOf(
            sampleInstrument("NATURALGAS26NOVFUT", MarketSegment.MCX, InstrumentType.FUTURES, "248.60"),
            sampleInstrument("CRUDEOIL26NOVFUT", MarketSegment.MCX, InstrumentType.FUTURES, "5842.00"),
            sampleInstrument("GOLD26DECFUT", MarketSegment.MCX, InstrumentType.FUTURES, "75840.00"),
            sampleInstrument("SILVERM26DECFUT", MarketSegment.MCX, InstrumentType.FUTURES, "90450.00"),
            sampleInstrument("COPPER26NOVFUT", MarketSegment.MCX, InstrumentType.FUTURES, "822.40"),
            sampleInstrument("ZINC26NOVSTOCK", MarketSegment.MCX, InstrumentType.STOCK, "278.40"),
            sampleInstrument("ALUMINIUM26DECFUT", MarketSegment.MCX, InstrumentType.FUTURES, "242.50")
        ).associateBy { it.symbol.uppercase() }

        assertEquals("NATURALGAS26NOVFUT", resolveLiveInstrument("NATURALGAS", quotes, "NATURALGAS")?.symbol)
        assertEquals("CRUDEOIL26NOVFUT", resolveLiveInstrument("CRUDEOIL", quotes, "CRUDEOIL")?.symbol)
        assertEquals("GOLD26DECFUT", resolveLiveInstrument("GOLD", quotes, "GOLD")?.symbol)
        assertEquals("SILVERM26DECFUT", resolveLiveInstrument("SILVER", quotes, "SILVER")?.symbol)
        assertEquals("COPPER26NOVFUT", resolveLiveInstrument("COPPER", quotes, "COPPER")?.symbol)
        assertEquals("ZINC26NOVSTOCK", resolveLiveInstrument("ZINC", quotes, "ZINC")?.symbol)
        assertEquals("ALUMINIUM26DECFUT", resolveLiveInstrument("ALUMINIUM", quotes, "ALUMINIUM")?.symbol)
    }

    @Test
    fun `public option pricing converts MCX spot properly and prevents deep-OTM stock option flat-lining`() {
        // MCX Natural Gas spot in INR (~250) with 250 CE strike moves sensibly when spot rises
        val ngLow = PublicMarketQuotePoller.computePublicOptionPremium(
            spot = 248.0,
            strike = 250.0,
            isCall = true,
            symbol = "NATURALGAS26NOV250CE",
            segment = MarketSegment.MCX,
            tickSize = 0.10
        )
        val ngHigh = PublicMarketQuotePoller.computePublicOptionPremium(
            spot = 256.0,
            strike = 250.0,
            isCall = true,
            symbol = "NATURALGAS26NOV250CE",
            segment = MarketSegment.MCX,
            tickSize = 0.10
        )
        assertTrue("MCX NATURALGAS CE should price above ₹5, was $ngLow", ngLow > 5.0)
        assertTrue("MCX NATURALGAS CE must rise when INR spot rises ($ngHigh vs $ngLow)", ngHigh > ngLow + 2.0)

        // Stock option whose static seed strike drifted >12% from live spot should still move, not pin at ₹0.05
        val tcsLow = PublicMarketQuotePoller.computePublicOptionPremium(
            spot = 3450.0,
            strike = 4200.0,
            isCall = true,
            symbol = "TCS26NOV4200CE",
            segment = MarketSegment.NSE,
            tickSize = 0.05
        )
        val tcsHigh = PublicMarketQuotePoller.computePublicOptionPremium(
            spot = 3510.0,
            strike = 4200.0,
            isCall = true,
            symbol = "TCS26NOV4200CE",
            segment = MarketSegment.NSE,
            tickSize = 0.05
        )
        assertTrue("Stock option premium should not pin at ₹0.05 floor, was $tcsLow", tcsLow > 10.0)
        assertTrue("Stock option premium should move when live spot moves ($tcsHigh vs $tcsLow)", tcsHigh > tcsLow)
    }

    @Test
    fun `StockOptionsMomentumEvaluator and CompositeSignalEngine generate both CE and PE signals even with flat volume`() {
        val now = Instant.parse("2026-11-12T06:00:00Z")
        val expandingBars = buildExpandingOptionCandles(base = 120.0, count = 30, now = now, volume = 0.0)
        val lastClose = expandingBars.last().close

        // 1. Call (CE) option signal with flat (0.0) polled volume and >10% live option drift (18%)
        val ceCtx = SignalContext(
            symbol = "NIFTY26NOV24500CE",
            segment = MarketSegment.NSE,
            candlesByTimeframe = mapOf(Timeframe.M5 to expandingBars),
            currentLtp = BigDecimal.valueOf(lastClose * 1.18),
            now = now,
            instrumentType = InstrumentType.OPTIONS
        )
        val evaluator = StockOptionsMomentumEvaluator()
        val ceSignal = evaluator.evaluate(ceCtx)
        assertNotNull("Expected CE option signal to generate", ceSignal)
        assertEquals(SignalDirection.LONG, ceSignal!!.direction)
        assertEquals(SignalStrategy.STOCK_OPTIONS_FLOW, ceSignal.strategy)

        val engine = CompositeSignalEngine(listOf(evaluator))
        val validatedCe = engine.evaluate(ceCtx)
        assertEquals("CompositeSignalEngine should keep CE signal within 35% option drift", 1, validatedCe.size)

        // 2. Put (PE) option signal (expanding put premium when underlying drops)
        val peCtx = SignalContext(
            symbol = "BANKNIFTY26NOV52000PE",
            segment = MarketSegment.NSE,
            candlesByTimeframe = mapOf(Timeframe.M5 to expandingBars),
            currentLtp = BigDecimal.valueOf(lastClose),
            now = now,
            instrumentType = InstrumentType.OPTIONS
        )
        val validatedPe = engine.evaluate(peCtx)
        assertEquals("Expected PE option signal to generate", 1, validatedPe.size)
        assertTrue(validatedPe.first().reasons.first().contains("Put (PE)"))
    }

    @Test
    fun `FnoStructurePlan populates explicit CE and PE strikes and uses Buy wording for bearish long puts`() {
        val bullScore = CompositeScore(
            score = 45,
            strength = 72,
            label = "Bullish",
            spot = 24518.0,
            strikeStep = 50.0,
            daysToExpiry = 3,
            pcr = 1.28,
            support = 24400.0,
            resistance = 24700.0,
            maxPain = 24500.0,
            votes = emptyMap(),
            breakdown = "Bullish PCR + OI",
            missingFactors = emptyList()
        )
        val bullPlan = FnoStructurePlan.plan(bullScore, holdMinutes = 120L, sessionMinutes = 375L)
        assertEquals(FnoStructure.LONG_OPTION, bullPlan.structure)
        assertEquals("CE", bullPlan.optionType)
        assertEquals(24500.0, bullPlan.optionStrike!!, 0.01)
        assertTrue(bullPlan.rationale.startsWith("Buy the ATM 24500 CE"))

        val bearScore = bullScore.copy(score = -48, label = "Bearish", spot = 52085.0, strikeStep = 100.0)
        val bearPlan = FnoStructurePlan.plan(bearScore, holdMinutes = 120L, sessionMinutes = 375L)
        assertEquals(FnoStructure.LONG_OPTION, bearPlan.structure)
        assertEquals("PE", bearPlan.optionType)
        assertEquals(52100.0, bearPlan.optionStrike!!, 0.01)
        assertTrue(
            "Bearish LONG_OPTION should say Buy the ATM 52100 PE, got: ${bearPlan.rationale}",
            bearPlan.rationale.startsWith("Buy the ATM 52100 PE")
        )
    }

    @Test
    fun `SeedData includes MCX NATURALGAS and balanced CE and PE options`() {
        val all = SeedData.seedInstruments()
        val symbols = all.map { it.symbol }.toSet()
        assertTrue("NATURALGAS26NOVFUT" in symbols)
        assertTrue("NATURALGAS26NOV250CE" in symbols)
        assertTrue("NATURALGAS26NOV240PE" in symbols)
        assertTrue("COPPER26NOVFUT" in symbols)
        assertTrue("NIFTY26NOV24400PE" in symbols)
        assertTrue("BANKNIFTY26NOV52200CE" in symbols)
        assertTrue("SENSEX26NOV80000PE" in symbols)
        val ceCount = all.count { it.type == InstrumentType.OPTIONS && it.optionType == OptionType.CE }
        val peCount = all.count { it.type == InstrumentType.OPTIONS && it.optionType == OptionType.PE }
        assertTrue("Expected at least 10 CE seed options, got $ceCount", ceCount >= 10)
        assertTrue("Expected at least 10 PE seed options, got $peCount", peCount >= 10)
    }

    private fun buildExpandingOptionCandles(
        base: Double,
        count: Int,
        now: Instant,
        volume: Double
    ): List<Candle> {
        val bars = mutableListOf<Candle>()
        var price = base
        for (i in 0 until count) {
            val open = price
            val step = if (i < count - 5) {
                if (i % 3 == 0) -0.8 else 1.2
            } else {
                3.5
            }
            val close = (open + step).coerceAtLeast(10.0)
            val high = maxOf(open, close) + 1.2
            val low = minOf(open, close) - 0.8
            bars.add(
                Candle(
                    timestamp = now.minusSeconds((count - i).toLong() * 300L),
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volume
                )
            )
            price = close
        }
        return bars
    }

    private fun sampleInstrument(
        symbol: String,
        segment: MarketSegment,
        type: InstrumentType,
        ltp: String
    ): Instrument = Instrument(
        symbol = symbol,
        displayName = symbol,
        segment = segment,
        type = type,
        lotSize = 1,
        tickSize = BigDecimal("0.05"),
        ltp = BigDecimal(ltp),
        previousClose = BigDecimal(ltp),
        dayHigh = BigDecimal(ltp),
        dayLow = BigDecimal(ltp),
        volume = 1_000L
    )
}
