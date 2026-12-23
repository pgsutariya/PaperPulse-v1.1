package com.example

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.hub.ToolAvailability
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.options.GammaRegime
import com.example.domain.options.OptionBuiltUpType
import com.example.domain.options.OptionsQuantLabEngine
import com.example.domain.options.WhatIfScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class OptionsQuantLabEngineTest {

    private fun buildSampleSnapshot(): OptionChainSnapshot {
        val spot = 24000.0
        val nowMillis = 1_760_000_000_000L
        val expiryMillis = nowMillis + 7L * 24L * 3600L * 1000L
        val expiryLabel = SimpleDateFormat("ddMMMyyyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }.format(Date(expiryMillis)).uppercase(Locale.US)
        val tYears = 7.0 / 365.0

        val strikes = listOf(23700, 23800, 23900, 24000, 24100, 24200, 24300)
        val rows = strikes.mapIndexed { idx, k ->
            val bdK = BigDecimal.valueOf(k.toLong())
            val isAtm = k == 24000
            val ceLtp = OptionGreeksCalculator.blackScholesPrice(spot, k.toDouble(), tYears, 0.065, 0.16, true)
            val peLtp = OptionGreeksCalculator.blackScholesPrice(spot, k.toDouble(), tYears, 0.065, 0.16, false)
            val ceGreeks = OptionGreeksCalculator.blackScholesGreeks(spot, k.toDouble(), tYears, 0.065, 0.16, true)
            val peGreeks = OptionGreeksCalculator.blackScholesGreeks(spot, k.toDouble(), tYears, 0.065, 0.16, false)

            // Heavy Put OI below spot, heavy Call OI above spot to create a clean zero-gamma flip near spot
            val ceOi = when {
                k >= 24100 -> 4_500_000L + idx * 300_000L
                else -> 600_000L
            }
            val peOi = when {
                k <= 23900 -> 4_800_000L + (3 - idx).coerceAtLeast(0) * 300_000L
                else -> 650_000L
            }

            // Inject distinct built-up quadrants & one massive UOA spike at 24100 CE
            val ceChg = when (k) { 24100 -> 35.0; 24000 -> -18.0; 23900 -> 12.0; else -> -8.0 }
            val ceOiChg = when (k) { 24100 -> 900_000L; 24000 -> 250_000L; 23900 -> -120_000L; else -> -80_000L }
            val ceVol = if (k == 24100) 12_000_000L else 300_000L

            OptionChainRow(
                strikePrice = bdK,
                isAtm = isAtm,
                call = OptionLegQuote(
                    symbol = "NIFTY${k}CE",
                    tradingSymbol = "NIFTY $k CE",
                    exchange = "NFO",
                    symbolToken = "${1000 + idx}",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 75,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = bdK,
                    optionType = OptionType.CE,
                    expiryLabel = expiryLabel,
                    ltp = BigDecimal.valueOf(ceLtp),
                    netChange = BigDecimal.valueOf(ceChg),
                    changePercent = BigDecimal.valueOf(if (ceLtp > 0) ceChg / ceLtp * 100.0 else 0.0),
                    openInterest = ceOi,
                    oiChange = ceOiChg,
                    volume = ceVol,
                    greeks = ceGreeks
                ),
                put = OptionLegQuote(
                    symbol = "NIFTY${k}PE",
                    tradingSymbol = "NIFTY $k PE",
                    exchange = "NFO",
                    symbolToken = "${2000 + idx}",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 75,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = bdK,
                    optionType = OptionType.PE,
                    expiryLabel = expiryLabel,
                    ltp = BigDecimal.valueOf(peLtp),
                    netChange = BigDecimal.valueOf(-ceChg),
                    changePercent = BigDecimal.valueOf(if (peLtp > 0) -ceChg / peLtp * 100.0 else 0.0),
                    openInterest = peOi,
                    oiChange = 100_000L,
                    volume = 280_000L,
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
            pcr = 1.0,
            maxPainStrike = BigDecimal.valueOf(24000L),
            atmIvPercent = 16.0,
            greeksSourceLabel = "BSM",
            updatedAtMillis = nowMillis
        )
    }

    @Test
    fun whatIfRespondsCorrectlyToSpotIvAndThetaShocks() {
        val snap = buildSampleSnapshot()

        val upSpot = OptionsQuantLabEngine.computeWhatIf(snap, WhatIfScenario(spotShockPercent = 2.0))
        val atmUp = upSpot.rows.first { it.isAtm }
        assertTrue("Call should gain on +2% spot shock", atmUp.call!!.priceChange > 0.0)
        assertTrue("Put should lose on +2% spot shock", atmUp.put!!.priceChange < 0.0)
        assertEquals(24480.0, upSpot.simulatedSpot, 1.0)

        val ivUp = OptionsQuantLabEngine.computeWhatIf(snap, WhatIfScenario(ivShockPoints = 5.0))
        assertTrue("Higher IV must expand ATM straddle", ivUp.atmStraddleChange > 0.0)

        val decayed = OptionsQuantLabEngine.computeWhatIf(snap, WhatIfScenario(daysElapsed = 3.0))
        assertTrue("Time decay must reduce ATM straddle", decayed.atmStraddleChange < 0.0)
    }

    @Test
    fun gexIdentifiesWallsAndZeroGammaFlip() {
        val snap = buildSampleSnapshot()
        val gex = OptionsQuantLabEngine.computeGexProfile(snap)

        assertNotNull("Expected call wall", gex.callWallStrike)
        assertNotNull("Expected put wall", gex.putWallStrike)
        assertTrue("Call wall should be above spot", gex.callWallStrike!!.toDouble() > gex.spotPrice)
        assertTrue("Put wall should be below spot", gex.putWallStrike!!.toDouble() < gex.spotPrice)
        assertNotNull("Expected interpolated zero-gamma flip between put and call walls", gex.zeroGammaFlipStrike)
        assertTrue(
            "Zero-gamma flip should lie near spot",
            gex.zeroGammaFlipStrike!! in 23850.0..24150.0
        )
        assertTrue(gex.regime in GammaRegime.entries)
    }

    @Test
    fun uoaAndBuiltUpClassifiesQuadrantsAndRanksSpikeFirst() {
        assertEquals(OptionBuiltUpType.LONG_BUILD_UP, OptionsQuantLabEngine.classifyBuiltUp(10.0, 500L))
        assertEquals(OptionBuiltUpType.SHORT_BUILD_UP, OptionsQuantLabEngine.classifyBuiltUp(-10.0, 500L))
        assertEquals(OptionBuiltUpType.SHORT_COVERING, OptionsQuantLabEngine.classifyBuiltUp(10.0, -500L))
        assertEquals(OptionBuiltUpType.LONG_UNWINDING, OptionsQuantLabEngine.classifyBuiltUp(-10.0, -500L))

        val snap = buildSampleSnapshot()
        val scan = OptionsQuantLabEngine.scanUnusualActivity(snap)
        assertTrue("Expected at least one UOA hit", scan.unusualCount >= 1)
        assertTrue("Top ranked UOA leg should be the injected 24100 CE spike", scan.items.first().symbol == "NIFTY24100CE")
        assertTrue(scan.items.first().isUnusual)
        assertTrue(scan.longBuildUpCount >= 1 && scan.shortBuildUpCount >= 1)
        assertTrue(scan.shortCoveringCount >= 1 && scan.longUnwindingCount >= 1)
    }

    @Test
    fun toolHubPromotesPhase2OptionsToolsToLive() {
        val promoted = listOf("opt_chain_what_if", "opt_gex", "opt_uoa")
        promoted.forEach { id ->
            val item = ToolHubRegistry.items.first { it.id == id }
            assertEquals("Expected $id to be LIVE", ToolAvailability.LIVE, item.availability)
            assertNotNull("Expected destination for $id", item.destination)
        }
    }
}
