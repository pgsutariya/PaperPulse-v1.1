package com.example.domain.options

import com.example.domain.model.OrderSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Pure-JVM unit tests for Phase 5 Options & Strategy pure-Kotlin domain logic:
 * - [OptionsPayoffCalculator] (single legs, spreads, straddles, condors, futures, breakevens, unlimited tails)
 * - [OptionsAnalyticsCalculator] (per-strike PCR, ATM straddle point, chain PCR, series dedup/capping)
 * - [SeededOptionChainGenerator] (exact 32 / 64 / 128 strike counts, intraday series, historical expiries)
 */
class OptionsToolsUnitTest {

    private fun bd(v: String) = BigDecimal(v)

    @Test
    fun `long call payoff matches intrinsic minus premium with unlimited upside`() {
        val leg = StrategyLeg(
            id = "lc1",
            underlying = "NIFTY",
            side = OrderSide.BUY,
            instrumentType = OptionLegInstrumentType.CE,
            strikePrice = bd("24000"),
            expiry = "27NOV2026",
            lots = 1,
            lotSize = 50,
            entryPrice = bd("200")
        )
        // Below strike: max loss = -200 * 50 = -10,000
        assertEquals(bd("-10000.00"), OptionsPayoffCalculator.legPayoffAtSpot(leg, bd("23500")))
        // At breakeven 24200: 0
        assertEquals(bd("0.00"), OptionsPayoffCalculator.legPayoffAtSpot(leg, bd("24200")))
        // Above breakeven 24500: (500 - 200) * 50 = +15,000
        assertEquals(bd("15000.00"), OptionsPayoffCalculator.legPayoffAtSpot(leg, bd("24500")))

        val analysis = OptionsPayoffCalculator.analyze(listOf(leg), bd("24000"))
        assertTrue(analysis.isUnlimitedProfit)
        assertNull(analysis.maxProfit)
        assertFalse(analysis.isUnlimitedLoss)
        assertEquals(bd("-10000.00"), analysis.maxLoss)
        assertEquals(bd("-10000.00"), analysis.netPremium)
        assertEquals(1, analysis.breakevens.size)
        assertEquals(0, analysis.breakevens.first().compareTo(bd("24200.00")))
    }

    @Test
    fun `bull call spread caps both max profit and max loss with exact breakeven`() {
        val longCall = StrategyLeg(
            id = "bcs1",
            underlying = "NIFTY",
            side = OrderSide.BUY,
            instrumentType = OptionLegInstrumentType.CE,
            strikePrice = bd("24000"),
            expiry = "27NOV2026",
            lots = 2,
            lotSize = 50,
            entryPrice = bd("220")
        )
        val shortCall = StrategyLeg(
            id = "bcs2",
            underlying = "NIFTY",
            side = OrderSide.SELL,
            instrumentType = OptionLegInstrumentType.CE,
            strikePrice = bd("24200"),
            expiry = "27NOV2026",
            lots = 2,
            lotSize = 50,
            entryPrice = bd("120")
        )
        // Qty = 100, net debit = 100 * 100 = -10,000; width = 200 => max profit = (200 - 100) * 100 = +10,000
        val analysis = OptionsPayoffCalculator.analyze(listOf(longCall, shortCall), bd("24050"))
        assertFalse(analysis.isUnlimitedProfit)
        assertFalse(analysis.isUnlimitedLoss)
        assertEquals(bd("10000.00"), analysis.maxProfit)
        assertEquals(bd("-10000.00"), analysis.maxLoss)
        assertEquals(bd("-10000.00"), analysis.netPremium)
        assertEquals(1, analysis.breakevens.size)
        assertEquals(0, analysis.breakevens.first().compareTo(bd("24100.00")))
    }

    @Test
    fun `short straddle yields two symmetric breakevens and unlimited upside loss`() {
        val shortCe = StrategyLeg(
            id = "ss1",
            underlying = "NIFTY",
            side = OrderSide.SELL,
            instrumentType = OptionLegInstrumentType.CE,
            strikePrice = bd("24000"),
            expiry = "27NOV2026",
            lots = 1,
            lotSize = 50,
            entryPrice = bd("150")
        )
        val shortPe = StrategyLeg(
            id = "ss2",
            underlying = "NIFTY",
            side = OrderSide.SELL,
            instrumentType = OptionLegInstrumentType.PE,
            strikePrice = bd("24000"),
            expiry = "27NOV2026",
            lots = 1,
            lotSize = 50,
            entryPrice = bd("150")
        )
        val analysis = OptionsPayoffCalculator.analyze(listOf(shortCe, shortPe), bd("24000"))
        assertFalse(analysis.isUnlimitedProfit)
        assertTrue(analysis.isUnlimitedLoss)
        assertNull(analysis.maxLoss)
        assertEquals(bd("15000.00"), analysis.maxProfit)
        assertEquals(bd("15000.00"), analysis.netPremium)
        assertEquals(2, analysis.breakevens.size)
        assertEquals(0, analysis.breakevens[0].compareTo(bd("23700.00")))
        assertEquals(0, analysis.breakevens[1].compareTo(bd("24300.00")))
    }

    @Test
    fun `futures leg computes linear P&L and contributes zero option premium`() {
        val shortFut = StrategyLeg(
            id = "fut1",
            underlying = "NIFTY",
            side = OrderSide.SELL,
            instrumentType = OptionLegInstrumentType.FUT,
            strikePrice = BigDecimal.ZERO,
            expiry = "27NOV2026",
            lots = 1,
            lotSize = 75,
            entryPrice = bd("24350")
        )
        assertEquals(bd("0.00"), OptionsPayoffCalculator.netOptionPremium(listOf(shortFut)))
        assertEquals(bd("7500.00"), OptionsPayoffCalculator.legPayoffAtSpot(shortFut, bd("24250")))
        assertEquals(bd("-7500.00"), OptionsPayoffCalculator.legPayoffAtSpot(shortFut, bd("24450")))
    }

    @Test
    fun `iron condor preset builds 4 legs with bounded profit and loss`() {
        val chain = SeededOptionChainGenerator.generateChain("NIFTY", strikeCount = 32, nowMillis = 1_760_000_000_000L)
        val legs = OptionsPayoffCalculator.buildPresetStrategy(
            preset = OptionStrategyPreset.IRON_CONDOR,
            underlying = "NIFTY",
            expiry = chain.expiry,
            atmStrike = chain.atmStrike,
            strikeStep = bd("50"),
            lotSize = 75
        ) { type, strike ->
            val row = chain.rows.minByOrNull { it.strikePrice.subtract(strike).abs() }
            if (type == OptionLegInstrumentType.CE) row?.call?.ltp ?: bd("50") else row?.put?.ltp ?: bd("50")
        }
        assertEquals(4, legs.size)
        val analysis = OptionsPayoffCalculator.analyze(legs, chain.spotPrice)
        assertFalse(analysis.isUnlimitedProfit)
        assertFalse(analysis.isUnlimitedLoss)
        assertNotNull(analysis.maxProfit)
        assertNotNull(analysis.maxLoss)
        assertTrue(analysis.maxProfit!! > BigDecimal.ZERO)
        assertTrue(analysis.maxLoss!! < BigDecimal.ZERO)
    }

    @Test
    fun `seeded option chain generates exact 32 64 128 strikes with all required fields`() {
        val now = 1_760_000_000_000L
        for (count in OptionsAnalyticsCalculator.SUPPORTED_STRIKE_COUNTS) {
            val snap = SeededOptionChainGenerator.generateChain("BANKNIFTY", strikeCount = count, nowMillis = now)
            assertEquals(count, snap.rows.size)
            assertTrue("Must mark an ATM row", snap.rows.any { it.isAtm })
            snap.rows.forEach { row ->
                val ce = row.call
                val pe = row.put
                assertNotNull(ce)
                assertNotNull(pe)
                assertTrue(ce!!.openInterest > 0L)
                assertTrue(ce.volume > 0L)
                assertTrue(ce.ltp > BigDecimal.ZERO)
                assertNotNull(ce.greeks)
                assertTrue(pe!!.openInterest > 0L)
                assertTrue(pe.volume > 0L)
                assertTrue(pe.ltp > BigDecimal.ZERO)
                assertNotNull(pe.greeks)
                val pcr = OptionsAnalyticsCalculator.strikePcr(row)
                assertNotNull(pcr)
                assertTrue(pcr!! > 0.0)
            }
        }
    }

    @Test
    fun `analytics calculator extracts ATM straddle, chain PCR, and deduplicates intraday series`() {
        val now = 1_760_000_000_000L
        val snap = SeededOptionChainGenerator.generateChain("NIFTY", strikeCount = 32, nowMillis = now)

        val straddle = OptionsAnalyticsCalculator.straddlePointFromSnapshot(snap)
        assertNotNull(straddle)
        assertEquals(straddle!!.ceLtp.add(straddle.peLtp), straddle.combinedPremium)

        val pcrPt = OptionsAnalyticsCalculator.pcrPointFromSnapshot(snap)
        assertEquals(snap.totalCallOi, pcrPt.totalCallOi)
        assertEquals(snap.totalPutOi, pcrPt.totalPutOi)
        assertEquals(snap.totalPutOi.toDouble() / snap.totalCallOi.toDouble(), pcrPt.pcr, 1e-6)

        // Dedup same timestamp and cap maxPoints
        var straddleHist = OptionsAnalyticsCalculator.appendStraddlePoint(emptyList(), straddle, maxPoints = 3)
        straddleHist = OptionsAnalyticsCalculator.appendStraddlePoint(straddleHist, straddle, maxPoints = 3)
        assertEquals(1, straddleHist.size)

        val seededStraddles = SeededOptionChainGenerator.generateSeededStraddleSeries(snap, pointsCount = 12)
        val seededPcrs = SeededOptionChainGenerator.generateSeededPcrSeries(snap, pointsCount = 12)
        assertEquals(12, seededStraddles.size)
        assertEquals(12, seededPcrs.size)

        val histExpiries = SeededOptionChainGenerator.historicalExpiries("NIFTY", nowMillis = now)
        assertEquals(6, histExpiries.size)
        assertTrue(histExpiries.all { it.entrySpot > BigDecimal.ZERO && it.settlementSpot > BigDecimal.ZERO })
    }
}
