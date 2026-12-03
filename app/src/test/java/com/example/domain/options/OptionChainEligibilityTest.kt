package com.example.domain.options

import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionChainEligibilityTest {

    private fun sampleInstrument(
        symbol: String,
        segment: MarketSegment,
        type: InstrumentType,
        optionType: OptionType? = null
    ): Instrument = Instrument(
        symbol = symbol,
        displayName = symbol,
        segment = segment,
        type = type,
        lotSize = 1,
        tickSize = BigDecimal("0.05"),
        ltp = BigDecimal("100.00"),
        previousClose = BigDecimal("99.00"),
        dayHigh = BigDecimal("102.00"),
        dayLow = BigDecimal("98.00"),
        volume = 1_000L,
        optionType = optionType
    )

    @Test
    fun eligibleIndianIndicesAndAliasesResolveCanonicalUnderlying() {
        assertEquals("NIFTY", OptionChainEligibility.resolveUnderlyingForSymbol("NIFTY"))
        assertEquals("NIFTY", OptionChainEligibility.resolveUnderlyingForSymbol("NIFTY 50"))
        assertEquals("NIFTY", OptionChainEligibility.resolveUnderlyingForSymbol("GIFT NIFTY"))
        assertEquals("BANKNIFTY", OptionChainEligibility.resolveUnderlyingForSymbol("BANKNIFTY"))
        assertEquals("BANKNIFTY", OptionChainEligibility.resolveUnderlyingForSymbol("NIFTY BANK"))
        assertEquals("SENSEX", OptionChainEligibility.resolveUnderlyingForSymbol("SENSEX"))
        assertEquals("SENSEX", OptionChainEligibility.resolveUnderlyingForSymbol("BSE SENSEX"))
        assertTrue(OptionChainEligibility.hasOptionChain("FINNIFTY"))
        assertTrue(OptionChainEligibility.hasOptionChain("MIDCPNIFTY"))
    }

    @Test
    fun eligibleNseFoStocksAndMcxCommoditiesResolveUnderlying() {
        val reliance = sampleInstrument("RELIANCE", MarketSegment.NSE, InstrumentType.STOCK)
        val gold = sampleInstrument("GOLD", MarketSegment.MCX, InstrumentType.FUTURES)

        assertEquals("RELIANCE", OptionChainEligibility.resolveUnderlying(reliance))
        assertEquals("GOLD", OptionChainEligibility.resolveUnderlying(gold))
        assertEquals("CRUDEOIL", OptionChainEligibility.resolveUnderlyingForSymbol("CRUDE WTI"))
        assertEquals("CRUDEOIL", OptionChainEligibility.resolveUnderlyingForSymbol("MCX:CRUDEOIL"))
    }

    @Test
    fun derivativeContractsMapBackToBaseUnderlying() {
        val niftyCall = sampleInstrument(
            symbol = "NIFTY27MAR24500CE",
            segment = MarketSegment.NSE,
            type = InstrumentType.OPTIONS,
            optionType = OptionType.CE
        )
        val relianceFut = sampleInstrument(
            symbol = "RELIANCE-FUT",
            segment = MarketSegment.NSE,
            type = InstrumentType.FUTURES
        )

        assertEquals("NIFTY", OptionChainEligibility.resolveUnderlying(niftyCall))
        assertEquals("RELIANCE", OptionChainEligibility.resolveUnderlying(relianceFut))
        assertTrue(OptionChainEligibility.hasOptionChain(niftyCall))
    }

    @Test
    fun ineligibleSegmentsGlobalBenchmarksAndNonFoStocksReturnNull() {
        val btc = sampleInstrument("BTCUSDT", MarketSegment.CRYPTO, InstrumentType.STOCK)
        val usdInr = sampleInstrument("USD/INR", MarketSegment.FOREX, InstrumentType.STOCK)
        val aapl = sampleInstrument("AAPL", MarketSegment.US_STOCK, InstrumentType.STOCK)
        val smallCap = sampleInstrument("RANDOMSMALLCAP", MarketSegment.NSE, InstrumentType.STOCK)

        assertNull(OptionChainEligibility.resolveUnderlying(btc))
        assertNull(OptionChainEligibility.resolveUnderlying(usdInr))
        assertNull(OptionChainEligibility.resolveUnderlying(aapl))
        assertNull(OptionChainEligibility.resolveUnderlying(smallCap))
        assertFalse(OptionChainEligibility.hasOptionChain(btc))

        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("DOW JONES"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("NASDAQ"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("INDIA VIX"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("US VIX"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("US 10Y"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("ETHUSDT"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("USD/INR"))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("RANDOMSMALLCAP"))
    }
}
