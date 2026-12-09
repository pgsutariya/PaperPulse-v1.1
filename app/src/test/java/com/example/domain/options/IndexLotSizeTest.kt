package com.example.domain.options

import com.example.domain.model.InstrumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The fallback lot-size table.
 *
 * Two things are worth pinning here. The first is the numbers themselves: they are the only place
 * in the app that claims to know an index's lot size without asking the broker, and they had gone
 * two exchange re-cuts stale before this test existed — a lot size wrong by 3x is a position three
 * times the size the user sized. The second is the resolution rule, which is what let a wrong
 * number in quietly: NIFTY is a prefix of NIFTYNXT50, so whichever of the two the lookup reaches
 * first decides the answer.
 */
class IndexLotSizeTest {

    @Test
    fun `the table holds the lot sizes the exchanges currently list`() {
        // Checked against the NSE and BSE index lot-size lists on IndexLotSize.AS_OF_DATE. If a
        // re-cut makes one of these fail, the fix is to update the table and that date together,
        // not to relax the assertion.
        assertEquals(65, IndexLotSize.forSymbol("NIFTY"))
        assertEquals(30, IndexLotSize.forSymbol("BANKNIFTY"))
        assertEquals(60, IndexLotSize.forSymbol("FINNIFTY"))
        assertEquals(120, IndexLotSize.forSymbol("MIDCPNIFTY"))
        assertEquals(25, IndexLotSize.forSymbol("NIFTYNXT50"))
        assertEquals(25, IndexLotSize.forSymbol("SENSEX"))
        assertEquals(75, IndexLotSize.forSymbol("SENSEX50"))
        assertEquals(30, IndexLotSize.forSymbol("BANKEX"))
        assertEquals(100, IndexLotSize.forSymbol("CRUDEOIL"))
    }

    @Test
    fun `no index name is shadowed by a shorter one it starts with`() {
        // The one that matters: NIFTYNXT50 and SENSEX50 both start with a shorter name in the same
        // table. Under first-match-wins they resolve to 65 and 25 instead of 25 and 75. Asserting
        // it for every entry means a future index cannot reintroduce the bug unnoticed.
        for ((name, lot) in IndexLotSize.lotSizesByIndex) {
            assertEquals("$name took another index's lot size", lot, IndexLotSize.forSymbol(name))
        }
    }

    @Test
    fun `a full contract symbol resolves to the same lot as its bare underlying`() {
        for ((name, lot) in IndexLotSize.lotSizesByIndex) {
            assertEquals(
                "$name's option contract resolved differently from the underlying",
                lot,
                IndexLotSize.forSymbol(name + "26DEC24000CE")
            )
            assertEquals(
                "$name's futures contract resolved differently from the underlying",
                lot,
                IndexLotSize.forSymbol(name + "26DECFUT")
            )
        }
    }

    @Test
    fun `an unmatched symbol yields null rather than a guess`() {
        assertNull(IndexLotSize.forSymbol("RELIANCE26DEC1400CE"))
        assertNull(IndexLotSize.forSymbol(""))
        assertNull(IndexLotSize.forSymbol("   "))
        // The caller decides what an unknown symbol costs, because the safe answer differs by
        // caller: the scrip parser wants 1, the chain's strategy builder wants its old literal.
        assertEquals(1, IndexLotSize.forSymbolOrDefault("RELIANCE26DEC1400CE", default = 1))
        assertEquals(50, IndexLotSize.forSymbolOrDefault("RELIANCE26DEC1400CE", default = 50))
        assertEquals(65, IndexLotSize.forSymbolOrDefault("NIFTY26DEC24000CE", default = 50))
    }

    @Test
    fun `lookup survives the casing and padding a hand-typed underlying arrives with`() {
        assertEquals(65, IndexLotSize.forSymbol("nifty"))
        assertEquals(25, IndexLotSize.forSymbol(" NiftyNxt50 "))
    }

    @Test
    fun `the seeded chain sizes every index it simulates from the same table`() {
        // The offline chain is what a paper trade fills against when the broker feed is down, so
        // its lots have to be the same numbers as the live path's. They were not: the generator's
        // own literals said NIFTY 75, FINNIFTY 65 and SENSEX 20. Going through the table also means
        // this fails loudly if an index name is dropped from it rather than at runtime.
        for ((name, lot) in IndexLotSize.lotSizesByIndex) {
            val chain = SeededOptionChainGenerator.generateChain(name, strikeCount = 8)
            val quote = chain.rows.firstNotNullOfOrNull { row -> row.call ?: row.put }
            assertNotNull("$name's seeded chain produced no quotes at all", quote)
            assertEquals(
                "$name's seeded chain does not carry its own lot size",
                lot,
                quote!!.lotSize
            )
        }
    }

    @Test
    fun `the table matches on name alone, so the caller has to gate on instrument type`() {
        // NIFTYBEES is an ETF that trades in single units, and its symbol starts with NIFTY. The
        // table cannot tell the difference, which is why the scrip parser checks for a STOCK first
        // instead of handing every NIFTY-prefixed symbol a lot of 65.
        assertEquals(65, IndexLotSize.forSymbol("NIFTYBEES-EQ"))
        assertEquals(
            1,
            com.example.data.feed.live.AngelOnePriceFeed
                .inferDefaultLotSize("NIFTYBEES-EQ", InstrumentType.STOCK)
        )
    }
}
