package com.example.domain.options

import com.example.domain.model.MarketSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class FootprintOptionStrikeMapperTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    private fun istMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ist).toInstant().toEpochMilli()

    @Test
    fun niftySniperLongAndShortSelectOneToTwoItmStrikesAndExactOneROptionRisk() {
        // Non-expiry Tuesday 10:15 IST; Nifty spot = 24,520, Futures SL = 24,500 (20 pts).
        val ts = istMillis(2025, 1, 14, 10, 15)

        val longPlan = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "NIFTY26NOVFUT",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 24_520.0,
            futuresStopLoss = 24_500.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = ts,
            isExpiryDayOverride = false
        )
        assertNotNull(longPlan)
        longPlan!!
        assertEquals("NIFTY", longPlan.underlying)
        assertEquals("CE", longPlan.optionType)
        assertEquals(24_450.0, longPlan.primaryStrike, 0.01)
        assertEquals(24_400.0, longPlan.secondaryStrike ?: 0.0, 0.01)
        assertEquals(0.65, longPlan.estimatedDelta, 0.001)
        assertEquals(20.0, longPlan.futuresStopPoints, 0.01)
        // Expected Option Loss = 20 * 0.65 = 13.0 pts
        assertEquals(13.0, longPlan.expectedOptionLossPoints, 0.01)
        assertFalse(longPlan.limitOrderOnly)

        val shortPlan = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 24_520.0,
            futuresStopLoss = 24_540.0,
            isLong = false,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = ts,
            isExpiryDayOverride = false
        )
        assertNotNull(shortPlan)
        shortPlan!!
        assertEquals("PE", shortPlan.optionType)
        assertEquals(24_550.0, shortPlan.primaryStrike, 0.01)
        assertEquals(24_600.0, shortPlan.secondaryStrike ?: 0.0, 0.01)
    }

    @Test
    fun scalpStyleSelectsAtmWithHalfDelta() {
        val ts = istMillis(2025, 1, 14, 10, 30)
        val scalp = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "NIFTY",
            spotOrFuturesPrice = 24_520.0,
            futuresStopLoss = 24_505.0,
            isLong = true,
            style = FootprintOptionStyle.SCALP,
            nowMillis = ts,
            isExpiryDayOverride = false
        )
        assertNotNull(scalp)
        scalp!!
        assertEquals(FootprintExpiryRegime.SCALP_ANY_DAY, scalp.regime)
        assertEquals(24_500.0, scalp.primaryStrike, 0.01)
        assertEquals(0.50, scalp.estimatedDelta, 0.001)
        assertEquals(7.5, scalp.expectedOptionLossPoints, 0.01)
    }

    @Test
    fun expiryMorningAndAfternoonGammaRegimesApplyCorrectly() {
        val morningTs = istMillis(2025, 1, 16, 10, 0) // Thursday expiry morning
        val morningPlan = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "NIFTY",
            spotOrFuturesPrice = 24_520.0,
            futuresStopLoss = 24_500.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = morningTs,
            isExpiryDayOverride = true
        )
        assertNotNull(morningPlan)
        assertEquals(FootprintExpiryRegime.EXPIRY_MORNING, morningPlan!!.regime)
        assertEquals(24_450.0, morningPlan.primaryStrike, 0.01)
        assertTrue(morningPlan.estimatedDelta in 0.60..0.65)

        val afternoonTs = istMillis(2025, 1, 16, 14, 15) // Thursday expiry afternoon Gamma
        val gammaPlan = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "NIFTY",
            spotOrFuturesPrice = 24_520.0,
            futuresStopLoss = 24_490.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = afternoonTs,
            isExpiryDayOverride = true,
            hasConfirmed15mSweep = true
        )
        assertNotNull(gammaPlan)
        assertEquals(FootprintExpiryRegime.EXPIRY_AFTERNOON_GAMMA, gammaPlan!!.regime)
        assertEquals(24_500.0, gammaPlan.primaryStrike, 0.01)
        assertEquals(24_550.0, gammaPlan.secondaryStrike ?: 0.0, 0.01)
        assertTrue(gammaPlan.estimatedDelta in 0.35..0.50)
    }

    @Test
    fun sensexAndAllOtherIndianIndicesResolveExactStrikeStepsAndLimitGuardrails() {
        val ts = istMillis(2025, 1, 15, 11, 0) // Wednesday

        val sensex = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "BSE:SENSEX",
            segment = MarketSegment.BSE,
            spotOrFuturesPrice = 81_240.0,
            futuresStopLoss = 81_190.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = ts,
            isExpiryDayOverride = false
        )!!
        assertEquals("SENSEX", sensex.underlying)
        assertEquals(100.0, sensex.strikeInterval, 0.01)
        assertTrue(sensex.limitOrderOnly)
        assertTrue(sensex.estimatedDelta in 0.55..0.65)

        val finnifty = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "FINNIFTY",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 23_820.0,
            futuresStopLoss = 23_790.0,
            isLong = true,
            nowMillis = ts
        )!!
        assertEquals("FINNIFTY", finnifty.underlying)
        assertEquals(50.0, finnifty.strikeInterval, 0.01)
        assertEquals(23_750.0, finnifty.primaryStrike, 0.01)
        assertTrue(finnifty.limitOrderOnly)

        val midcp = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "MIDCPNIFTY",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 12_610.0,
            futuresStopLoss = 12_590.0,
            isLong = true,
            nowMillis = ts
        )!!
        assertEquals("MIDCPNIFTY", midcp.underlying)
        assertEquals(25.0, midcp.strikeInterval, 0.01)
        assertEquals(12_575.0, midcp.primaryStrike, 0.01)

        val bankex = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "BSE:BANKEX",
            segment = MarketSegment.BSE,
            spotOrFuturesPrice = 58_430.0,
            futuresStopLoss = 58_350.0,
            isLong = true,
            nowMillis = ts
        )!!
        assertEquals("BANKEX", bankex.underlying)
        assertEquals(100.0, bankex.strikeInterval, 0.01)
        assertTrue(bankex.limitOrderOnly)

        val sensex50 = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "SENSEX50",
            segment = MarketSegment.BSE,
            spotOrFuturesPrice = 25_415.0,
            futuresStopLoss = 25_385.0,
            isLong = true,
            nowMillis = ts
        )!!
        assertEquals("SENSEX50", sensex50.underlying)
        assertEquals(50.0, sensex50.strikeInterval, 0.01)
        assertNotNull(sensex50.alternateInstrumentNote)
    }

    @Test
    fun mcxCommoditiesRespectStrikeStepAndEveningLiquidityWindow() {
        val morningTs = istMillis(2025, 1, 14, 11, 0)
        val eveningTs = istMillis(2025, 1, 14, 20, 0)

        val crude = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "CRUDEOIL26NOVFUT",
            segment = MarketSegment.MCX,
            spotOrFuturesPrice = 6_020.0,
            futuresStopLoss = 5_990.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = eveningTs
        )!!
        assertEquals("CRUDEOIL", crude.underlying)
        assertEquals(50.0, crude.strikeInterval, 0.01)
        assertEquals(5_950.0, crude.primaryStrike, 0.01)

        val natGas = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "NATURALGAS26NOVFUT",
            segment = MarketSegment.MCX,
            spotOrFuturesPrice = 242.0,
            futuresStopLoss = 238.0,
            isLong = true,
            nowMillis = eveningTs
        )!!
        assertEquals("NATURALGAS", natGas.underlying)
        assertEquals(5.0, natGas.strikeInterval, 0.01)
        assertEquals(FootprintExecutionMode.MCX_OPTIONS, natGas.executionMode)

        val copper = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "COPPER",
            segment = MarketSegment.MCX,
            spotOrFuturesPrice = 822.0,
            futuresStopLoss = 817.0,
            isLong = true,
            nowMillis = eveningTs
        )!!
        assertEquals("COPPER", copper.underlying)
        assertEquals(5.0, copper.strikeInterval, 0.01)

        val goldMorning = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "GOLD26DECFUT",
            segment = MarketSegment.MCX,
            spotOrFuturesPrice = 78_420.0,
            futuresStopLoss = 78_320.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = morningTs
        )!!
        assertEquals(78_400.0, goldMorning.primaryStrike, 0.01)
        assertEquals(0.50, goldMorning.estimatedDelta, 0.001)
        assertFalse("MCX Gold outside 6-10:30 PM IST should warn on liquidity", goldMorning.liquidityWindowOk)

        val goldEvening = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "GOLD26DECFUT",
            segment = MarketSegment.MCX,
            spotOrFuturesPrice = 78_420.0,
            futuresStopLoss = 78_320.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = eveningTs
        )!!
        assertTrue("MCX Gold during 6-10:30 PM IST is liquid", goldEvening.liquidityWindowOk)
    }

    @Test
    fun indianFoStocksStockFuturesAndCashStocksRouteAccurately() {
        val ts = istMillis(2025, 1, 14, 10, 45)

        // Liquid NSE F&O stock (RELIANCE) -> Monthly Stock F&O Option + Futures fallback
        val reliance = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 1_284.0,
            futuresStopLoss = 1_272.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = ts
        )!!
        assertEquals(FootprintExecutionMode.STOCK_FNO, reliance.executionMode)
        assertEquals("RELIANCE", reliance.underlying)
        assertEquals(20.0, reliance.strikeInterval, 0.01)
        assertEquals(1_260.0, reliance.primaryStrike, 0.01)
        assertTrue(reliance.limitOrderOnly)
        assertTrue(reliance.hasOptionOverlay)
        assertTrue(reliance.alternateInstrumentNote?.contains("RELIANCE FUT") == true)

        // Explicit Stock Futures contract -> maps back to base F&O stock
        val hdfcFut = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "HDFCBANK26NOVFUT",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 1_745.0,
            futuresStopLoss = 1_760.0,
            isLong = false,
            style = FootprintOptionStyle.SCALP,
            nowMillis = ts
        )!!
        assertEquals(FootprintExecutionMode.STOCK_FNO, hdfcFut.executionMode)
        assertEquals("HDFCBANK", hdfcFut.underlying)
        assertEquals("PE", hdfcFut.optionType)
        assertEquals(0.50, hdfcFut.estimatedDelta, 0.001)

        // Cash-only non-F&O stock -> Cash Equity 1:1 Delta, no fabricated option strike
        val cashStock = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "MAZDOCKCASH",
            segment = MarketSegment.NSE,
            spotOrFuturesPrice = 420.0,
            futuresStopLoss = 412.0,
            isLong = true,
            nowMillis = ts
        )!!
        assertEquals(FootprintExecutionMode.CASH_EQUITY, cashStock.executionMode)
        assertFalse(cashStock.hasOptionOverlay)
        assertEquals(1.0, cashStock.estimatedDelta, 0.001)
        assertEquals(8.0, cashStock.expectedOptionLossPoints, 0.01)

        // US Stock -> Cash Equity in USD
        val aapl = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "AAPL",
            segment = MarketSegment.US_STOCK,
            spotOrFuturesPrice = 228.50,
            futuresStopLoss = 226.00,
            isLong = true,
            nowMillis = istMillis(2025, 1, 14, 20, 0)
        )!!
        assertEquals(FootprintExecutionMode.CASH_EQUITY, aapl.executionMode)
        assertEquals("$", aapl.unitLabel)
        assertEquals(2.50, aapl.futuresStopPoints, 0.01)
        assertFalse(aapl.hasOptionOverlay)
    }

    @Test
    fun cryptoMarketsSupportPerpsAndBtcEthOptionOverlay() {
        val usSessionTs = istMillis(2025, 1, 14, 20, 30) // Tuesday evening IST (peak US crypto)
        val weekendTs = istMillis(2025, 1, 18, 20, 30)   // Saturday evening IST

        val btc = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "BTCUSDT",
            segment = MarketSegment.CRYPTO,
            spotOrFuturesPrice = 95_200.0,
            futuresStopLoss = 94_700.0,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = usSessionTs
        )!!
        assertEquals(FootprintExecutionMode.CRYPTO_PERP, btc.executionMode)
        assertEquals("BTC", btc.underlying)
        assertEquals("$", btc.unitLabel)
        assertTrue(btc.hasOptionOverlay)
        assertEquals(500.0, btc.strikeInterval, 0.01)
        assertEquals(94_500.0, btc.primaryStrike, 0.01)
        assertEquals(325.0, btc.expectedOptionLossPoints, 0.01) // 500 * 0.65
        assertTrue(btc.liquidityWindowOk)

        val solWeekend = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "SOLUSDT",
            segment = MarketSegment.CRYPTO,
            spotOrFuturesPrice = 195.0,
            futuresStopLoss = 191.5,
            isLong = true,
            nowMillis = weekendTs
        )!!
        assertEquals(FootprintExecutionMode.CRYPTO_PERP, solWeekend.executionMode)
        assertEquals("SOL", solWeekend.underlying)
        assertFalse(solWeekend.hasOptionOverlay)
        assertEquals(1.0, solWeekend.estimatedDelta, 0.001)
        assertFalse("Weekend crypto should flag thinner books", solWeekend.liquidityWindowOk)
    }

    @Test
    fun forexCmeProxyAndIndianCurrencyCdsMapPipsAndStrikes() {
        val nyOverlapTs = istMillis(2025, 1, 14, 19, 0) // 19:00 IST = NY/London overlap
        val cdsMorningTs = istMillis(2025, 1, 14, 11, 30)

        val eurUsd = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "EUR/USD",
            segment = MarketSegment.FOREX,
            spotOrFuturesPrice = 1.0850,
            futuresStopLoss = 1.0832,
            isLong = true,
            nowMillis = nyOverlapTs
        )!!
        assertEquals(FootprintExecutionMode.FOREX_CME_PROXY, eurUsd.executionMode)
        assertEquals("EURUSD", eurUsd.underlying)
        assertEquals("CME:6E1!", eurUsd.venueProxyLabel)
        assertEquals("pips", eurUsd.unitLabel)
        assertEquals(18.0, eurUsd.futuresStopPoints, 0.05)
        assertTrue(eurUsd.liquidityWindowOk)
        assertFalse(eurUsd.hasOptionOverlay)

        val xauUsd = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "XAUUSD",
            segment = MarketSegment.FOREX,
            spotOrFuturesPrice = 2_650.0,
            futuresStopLoss = 2_638.0,
            isLong = true,
            nowMillis = nyOverlapTs
        )!!
        assertEquals("COMEX:GC1!", xauUsd.venueProxyLabel)
        assertEquals("$", xauUsd.unitLabel)
        assertEquals(12.0, xauUsd.futuresStopPoints, 0.01)

        val usdInr = FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = "USDINR",
            segment = MarketSegment.FOREX,
            spotOrFuturesPrice = 84.35,
            futuresStopLoss = 84.15,
            isLong = true,
            style = FootprintOptionStyle.SNIPER,
            nowMillis = cdsMorningTs
        )!!
        assertEquals(FootprintExecutionMode.INR_CURRENCY_FNO, usdInr.executionMode)
        assertEquals("USDINR", usdInr.underlying)
        assertEquals(0.25, usdInr.strikeInterval, 0.001)
        assertEquals(84.00, usdInr.primaryStrike, 0.001)
        assertTrue(usdInr.limitOrderOnly)
        assertTrue(usdInr.liquidityWindowOk)

        // Invalid inputs gracefully return null.
        assertNull(
            FootprintOptionStrikeMapper.mapSignalToOption(
                symbol = "NIFTY",
                spotOrFuturesPrice = 0.0,
                futuresStopLoss = 0.0,
                isLong = true
            )
        )
        assertNull(
            FootprintOptionStrikeMapper.mapSignalToOption(
                symbol = "   ",
                spotOrFuturesPrice = 100.0,
                futuresStopLoss = 95.0,
                isLong = true
            )
        )
    }
}
