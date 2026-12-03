package com.example.domain.pattern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroSLCalculatorTest {

    @Test
    fun resolveProfile_mapsGoldCryptoIndexAndEquitySymbols() {
        assertEquals(InstrumentRiskProfile.GOLD, MicroSLCalculator.resolveProfile("GOLDM"))
        assertEquals(InstrumentRiskProfile.GOLD, MicroSLCalculator.resolveProfile("XAUUSD"))
        assertEquals(InstrumentRiskProfile.BTC_CRYPTO, MicroSLCalculator.resolveProfile("BTCUSDT"))
        assertEquals(InstrumentRiskProfile.INDEX, MicroSLCalculator.resolveProfile("NIFTY 50"))
        assertEquals(InstrumentRiskProfile.EQUITY, MicroSLCalculator.resolveProfile("RELIANCE"))
    }

    @Test
    fun calculate_longAndShortRespectStructureBufferAndRMultiples() {
        val longResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.LONG,
                entryPrice = 1000.0,
                structureExtreme = 992.0,
                atr = 10.0,
                profile = InstrumentRiskProfile.EQUITY, // buffer = 0.15 * 10 = 1.5 -> rawRisk = 9.5 (within 3.5..20)
                riskRewardT1 = 2.0,
                riskRewardT2 = 3.0
            )
        )

        assertFalse(longResult.wasClampedToMin)
        assertFalse(longResult.wasClampedToMax)
        assertEquals(1.5, longResult.bufferApplied, 1e-9)
        assertEquals(990.5, longResult.stopLoss, 1e-9)
        assertEquals(9.5, longResult.riskDistance, 1e-9)
        assertEquals(1019.0, longResult.target1, 1e-9)
        assertEquals(1028.5, longResult.target2, 1e-9)

        val shortResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.SHORT,
                entryPrice = 1000.0,
                structureExtreme = 1008.0,
                atr = 10.0,
                profile = InstrumentRiskProfile.EQUITY,
                riskRewardT1 = 2.0,
                riskRewardT2 = 3.0
            )
        )

        assertEquals(1009.5, shortResult.stopLoss, 1e-9)
        assertEquals(9.5, shortResult.riskDistance, 1e-9)
        assertEquals(981.0, shortResult.target1, 1e-9)
        assertEquals(971.5, shortResult.target2, 1e-9)
    }

    @Test
    fun calculate_clampsOverTightAndOverWideStopsAndAppliesWiderGoldBtcBuffers() {
        // Too tight -> clamped to minRisk (0.35 * 20 = 7.0)
        val tight = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.LONG,
                entryPrice = 1000.0,
                structureExtreme = 999.5,
                atr = 20.0,
                profile = InstrumentRiskProfile.EQUITY
            )
        )
        assertTrue(tight.wasClampedToMin)
        assertFalse(tight.wasClampedToMax)
        assertEquals(7.0, tight.riskDistance, 1e-9)

        // Too wide -> clamped to maxRisk (2.0 * 20 = 40.0)
        val wide = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.SHORT,
                entryPrice = 1000.0,
                structureExtreme = 1090.0,
                atr = 20.0,
                profile = InstrumentRiskProfile.EQUITY
            )
        )
        assertTrue(wide.wasClampedToMax)
        assertFalse(wide.wasClampedToMin)
        assertEquals(40.0, wide.riskDistance, 1e-9)

        // Gold and BTC profiles apply wider ATR buffers than Equity for identical geometry
        val eq = MicroSLCalculator.calculate(
            MicroSLRequest(TradeSide.LONG, 1000.0, 990.0, 10.0, InstrumentRiskProfile.EQUITY)
        )
        val gold = MicroSLCalculator.calculate(
            MicroSLRequest(TradeSide.LONG, 1000.0, 990.0, 10.0, InstrumentRiskProfile.GOLD)
        )
        val btc = MicroSLCalculator.calculate(
            MicroSLRequest(TradeSide.LONG, 1000.0, 990.0, 10.0, InstrumentRiskProfile.BTC_CRYPTO)
        )
        assertTrue(gold.bufferApplied > eq.bufferApplied)
        assertTrue(btc.bufferApplied > gold.bufferApplied)
    }
}
