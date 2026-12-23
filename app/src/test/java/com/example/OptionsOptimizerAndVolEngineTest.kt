package com.example

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.hub.ToolAvailability
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.model.OrderSide
import com.example.domain.options.OptionsOptimizerAndVolEngine
import com.example.domain.options.RepairPositionSide
import com.example.domain.options.StrategyOptimizerInput
import com.example.domain.options.StrategyRepairInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class OptionsOptimizerAndVolEngineTest {

    private fun buildRichChain(): OptionChainSnapshot {
        val spot = 24000.0
        val nowMillis = 1_760_000_000_000L
        val expiryMillis = nowMillis + 10L * 24L * 3600L * 1000L
        val expiryLabel = SimpleDateFormat("ddMMMyyyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }.format(Date(expiryMillis)).uppercase(Locale.US)
        val tYears = 10.0 / 365.0

        val strikes = (-5..5).map { 24000 + it * 100 }
        val rows = strikes.mapIndexed { idx, k ->
            val bdK = BigDecimal.valueOf(k.toLong())
            val isAtm = k == 24000
            // Realistic downside put skew smile
            val peIv = 0.15 + if (k < 24000) ((24000 - k) / 100.0) * 0.012 else 0.002
            val ceIv = 0.15 + if (k > 24000) ((k - 24000) / 100.0) * 0.006 else 0.002

            val ceLtp = OptionGreeksCalculator.blackScholesPrice(spot, k.toDouble(), tYears, 0.065, ceIv, true)
            val peLtp = OptionGreeksCalculator.blackScholesPrice(spot, k.toDouble(), tYears, 0.065, peIv, false)
            val ceGreeks = OptionGreeksCalculator.blackScholesGreeks(spot, k.toDouble(), tYears, 0.065, ceIv, true)
            val peGreeks = OptionGreeksCalculator.blackScholesGreeks(spot, k.toDouble(), tYears, 0.065, peIv, false)

            OptionChainRow(
                strikePrice = bdK,
                isAtm = isAtm,
                call = OptionLegQuote(
                    symbol = "NIFTY${k}CE",
                    tradingSymbol = "NIFTY $k CE",
                    exchange = "NFO",
                    symbolToken = "${3000 + idx}",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 75,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = bdK,
                    optionType = OptionType.CE,
                    expiryLabel = expiryLabel,
                    ltp = BigDecimal.valueOf(ceLtp),
                    openInterest = 1_500_000L,
                    volume = 500_000L,
                    greeks = ceGreeks
                ),
                put = OptionLegQuote(
                    symbol = "NIFTY${k}PE",
                    tradingSymbol = "NIFTY $k PE",
                    exchange = "NFO",
                    symbolToken = "${4000 + idx}",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 75,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = bdK,
                    optionType = OptionType.PE,
                    expiryLabel = expiryLabel,
                    ltp = BigDecimal.valueOf(peLtp),
                    openInterest = 1_600_000L,
                    volume = 520_000L,
                    greeks = peGreeks
                )
            )
        }

        return OptionChainSnapshot(
            underlying = "NIFTY",
            exchange = "NFO",
            spotPrice = BigDecimal.valueOf(spot),
            spotChange = BigDecimal.ZERO,
            spotChangePercent = BigDecimal.ZERO,
            expiry = expiryLabel,
            availableExpiries = listOf(expiryLabel),
            rows = rows,
            atmStrike = BigDecimal.valueOf(24000L),
            totalCallOi = rows.sumOf { it.call?.openInterest ?: 0L },
            totalPutOi = rows.sumOf { it.put?.openInterest ?: 0L },
            pcr = 1.07,
            maxPainStrike = BigDecimal.valueOf(24000L),
            atmIvPercent = 15.2,
            greeksSourceLabel = "BSM",
            updatedAtMillis = nowMillis
        )
    }

    @Test
    fun optimizerRanksDirectionalAndNeutralStrategiesCorrectly() {
        val snap = buildRichChain()

        val bullRanked = OptionsOptimizerAndVolEngine.optimizeStrategies(
            snap,
            StrategyOptimizerInput(targetSpotMovePercent = 4.0, horizonDays = 5.0, maxRiskRupees = 200_000.0)
        )
        assertTrue("Expected non-empty candidates", bullRanked.size >= 8)
        assertTrue("Top bullish candidate must profit at +4%", bullRanked.first().projectedPnlAtTargetRupees > 0.0)

        val bearRanked = OptionsOptimizerAndVolEngine.optimizeStrategies(
            snap,
            StrategyOptimizerInput(targetSpotMovePercent = -4.0, horizonDays = 5.0, maxRiskRupees = 200_000.0)
        )
        assertTrue("Top bearish candidate must profit at -4%", bearRanked.first().projectedPnlAtTargetRupees > 0.0)

        val flatRanked = OptionsOptimizerAndVolEngine.optimizeStrategies(
            snap,
            StrategyOptimizerInput(targetSpotMovePercent = 0.0, horizonDays = 7.0, maxRiskRupees = 200_000.0)
        )
        val ironFly = flatRanked.firstOrNull { it.id == "iron_fly" }
        assertNotNull(ironFly)
        assertTrue("Iron Butterfly should harvest positive theta on flat target", ironFly!!.projectedPnlAtTargetRupees > 0.0)
    }

    @Test
    fun repairGeneratesRatioAndCollarPlansForLongAndShort() {
        val snap = buildRichChain()

        val longPlans = OptionsOptimizerAndVolEngine.generateRepairPlans(
            snap,
            StrategyRepairInput(side = RepairPositionSide.LONG, entryPrice = 25000.0, currentSpot = 24000.0, quantity = 75)
        )
        assertEquals(2, longPlans.size)
        val callRatio = longPlans.first()
        assertTrue(callRatio.title.contains("1×2 Call"))
        assertEquals(1, callRatio.legs.first { it.side == OrderSide.BUY }.lots)
        assertEquals(2, callRatio.legs.first { it.side == OrderSide.SELL }.lots)

        val shortPlans = OptionsOptimizerAndVolEngine.generateRepairPlans(
            snap,
            StrategyRepairInput(side = RepairPositionSide.SHORT, entryPrice = 23000.0, currentSpot = 24000.0, quantity = 75)
        )
        assertEquals(2, shortPlans.size)
        assertTrue(shortPlans.first().title.contains("1×2 Put"))
    }

    @Test
    fun volGridCapturesPutSkewAndDteColumns() {
        val snap = buildRichChain()
        val grid = OptionsOptimizerAndVolEngine.computeVolGrid(snap)
        assertEquals(3, grid.dteColumns.size)
        assertTrue("Expected positive put-call skew from injected put smile", grid.putCallSkewPts > 0.0)
        assertTrue("Expected positive straddle breakeven %", grid.straddleBreakevenPct > 0.0)
        assertTrue(grid.rows.any { it.isAtm })
    }

    @Test
    fun toolHubPromotesOptimizerRepairAndVolGridToLive() {
        listOf("opt_vol_grid", "str_optimizer", "str_repair").forEach { id ->
            val item = ToolHubRegistry.items.first { it.id == id }
            assertEquals("Expected $id to be LIVE", ToolAvailability.LIVE, item.availability)
            assertNotNull("Expected destination for $id", item.destination)
        }
    }
}
