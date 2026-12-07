package com.example.domain.watchlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the whole pure side of watchlist import/export: the CSV and JSON parsers, the
 * normalisation of the forms other platforms write, duplicate and capacity handling, and the
 * round trip through PaperPulse's own JSON.
 */
class WatchlistTransferTest {

    /** Stands in for the instrument universe plus the broker's scrip master. */
    private fun universeOf(vararg symbols: String): SymbolLookup {
        val known = symbols.toSet()
        return SymbolLookup { key -> known.firstOrNull { it.equals(key, ignoreCase = true) } }
    }

    private fun planOf(
        text: String,
        lookup: SymbolLookup,
        existing: Set<String> = emptySet(),
        capacity: Int = 250,
        fileNameHint: String? = null
    ): WatchlistImportPlan = WatchlistImportPlanner.plan(
        parsed = WatchlistTransferCodec.parse(text, fileNameHint),
        existingSymbols = existing,
        remainingCapacity = capacity,
        lookup = lookup
    )

    @Test
    fun `a bare CSV with no header imports every line in order`() {
        val plan = planOf(
            text = "RELIANCE\nTCS\nHDFCBANK\n",
            lookup = universeOf("RELIANCE", "TCS", "HDFCBANK")
        )

        assertEquals(WatchlistTransferFormat.CSV, plan.format)
        assertEquals(listOf("RELIANCE", "TCS", "HDFCBANK"), plan.symbolsToAdd)
        assertTrue(plan.rejected.isEmpty())
    }

    @Test
    fun `a header row is skipped instead of being imported as a symbol`() {
        val plan = planOf(
            text = "Symbol,Exchange\nRELIANCE,NSE\nTCS,NSE\n",
            lookup = universeOf("RELIANCE", "TCS")
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        assertEquals(1, plan.ignoredLineCount)
        assertTrue(plan.rejected.isEmpty())
    }

    @Test
    fun `the TradingView EXCHANGE colon SYMBOL form resolves to the app symbol`() {
        val plan = planOf(
            text = "NSE:RELIANCE\nBSE:SBIN\nBINANCE:BTCUSDT\nMCX:GOLD\n",
            lookup = universeOf("RELIANCE", "BSE:SBIN", "BTCUSDT", "GOLD")
        )

        assertEquals(listOf("RELIANCE", "BSE:SBIN", "BTCUSDT", "GOLD"), plan.symbolsToAdd)
    }

    @Test
    fun `the Yahoo SYMBOL dot NS form resolves to the app symbol`() {
        val plan = planOf(
            text = "RELIANCE.NS\nSBIN.BO\n",
            lookup = universeOf("RELIANCE", "BSE:SBIN")
        )

        assertEquals(listOf("RELIANCE", "BSE:SBIN"), plan.symbolsToAdd)
    }

    @Test
    fun `a BSE row falls back to the bare symbol when the exchange-qualified one is unknown`() {
        // The app writes BSE cash symbols as "BSE:SBIN", but a name that only exists on NSE in this
        // install must still import rather than be reported as unknown.
        val plan = planOf(
            text = "BSE:TATAMOTORS\n",
            lookup = universeOf("TATAMOTORS")
        )

        assertEquals(listOf("TATAMOTORS"), plan.symbolsToAdd)
    }

    @Test
    fun `the NSE cash -EQ suffix is stripped before resolution`() {
        val plan = planOf(text = "INFY-EQ\n", lookup = universeOf("INFY"))

        assertEquals(listOf("INFY"), plan.symbolsToAdd)
    }

    @Test
    fun `lower case rows are canonicalised to upper case`() {
        val plan = planOf(text = "reliance\nnse:tcs\n", lookup = universeOf("RELIANCE", "TCS"))

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
    }

    @Test
    fun `blank lines and comments are counted, not reported as failures`() {
        val plan = planOf(
            text = "\nRELIANCE\n\n# exported from somewhere\n   \nTCS\n",
            lookup = universeOf("RELIANCE", "TCS")
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        assertEquals(4, plan.ignoredLineCount)
        assertTrue(plan.rejected.isEmpty())
    }

    @Test
    fun `an unresolvable row is reported with its line number and text, never dropped`() {
        val plan = planOf(
            text = "RELIANCE\nNOTAREALTICKER\nTCS\n",
            lookup = universeOf("RELIANCE", "TCS")
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        assertEquals(1, plan.rejected.size)
        val failure = plan.rejected.single()
        assertEquals(2, failure.lineNumber)
        assertEquals("NOTAREALTICKER", failure.rawText)
        assertEquals(WatchlistImportRejection.UNKNOWN_SYMBOL, failure.reason)
        // Every line of the file is accounted for: three rows in, three rows out.
        assertEquals(3, plan.rows.size)
    }

    @Test
    fun `a line that is not a symbol at all is reported as such`() {
        val plan = planOf(
            text = "RELIANCE\nhttps://example.com/some/watchlist\n",
            lookup = universeOf("RELIANCE")
        )

        assertEquals(listOf("RELIANCE"), plan.symbolsToAdd)
        assertEquals(WatchlistImportRejection.NOT_A_SYMBOL, plan.rejected.single().reason)
    }

    @Test
    fun `a repeated symbol is reported as a duplicate and added once`() {
        val plan = planOf(
            text = "RELIANCE\nNSE:RELIANCE\nreliance\nTCS\n",
            lookup = universeOf("RELIANCE", "TCS")
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        assertEquals(2, plan.duplicates.size)
        assertEquals(listOf(2, 3), plan.duplicates.map { it.lineNumber })
    }

    @Test
    fun `a symbol the target watchlist already holds is reported separately from a failure`() {
        val plan = planOf(
            text = "RELIANCE\nTCS\n",
            lookup = universeOf("RELIANCE", "TCS"),
            existing = setOf("RELIANCE")
        )

        assertEquals(listOf("TCS"), plan.symbolsToAdd)
        assertEquals("RELIANCE", plan.alreadyInList.single().symbol)
        assertTrue(plan.rejected.isEmpty())
    }

    @Test
    fun `rows past the remaining capacity are reported as the list being full`() {
        val plan = planOf(
            text = "RELIANCE\nTCS\nINFY\n",
            lookup = universeOf("RELIANCE", "TCS", "INFY"),
            capacity = 2
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        val full = plan.rejected.single()
        assertEquals(WatchlistImportRejection.LIST_FULL, full.reason)
        assertEquals(3, full.lineNumber)
    }

    @Test
    fun `a duplicate does not consume a free slot`() {
        val plan = planOf(
            text = "RELIANCE\nRELIANCE\nTCS\n",
            lookup = universeOf("RELIANCE", "TCS"),
            capacity = 2
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        assertTrue(plan.rejected.isEmpty())
    }

    @Test
    fun `a quoted company name column does not shift the symbol column`() {
        val plan = planOf(
            text = "Symbol,Name\nRELIANCE,\"Reliance Industries, Ltd\"\nTCS,\"Tata Consultancy\"\n",
            lookup = universeOf("RELIANCE", "TCS")
        )

        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
    }

    @Test
    fun `an exchange column qualifies a symbol that carries no prefix`() {
        val plan = planOf(
            text = "SBIN,BSE\n",
            lookup = universeOf("BSE:SBIN")
        )

        assertEquals(listOf("BSE:SBIN"), plan.symbolsToAdd)
    }

    @Test
    fun `CSV export writes one exchange-qualified symbol per line with no header`() {
        val csv = WatchlistTransferCodec.toCsv(
            WatchlistExportDocument(
                watchlistName = "Movers",
                symbols = listOf(
                    WatchlistExportSymbol("RELIANCE", venue = "NSE"),
                    WatchlistExportSymbol("SBIN", venue = "BSE"),
                    WatchlistExportSymbol("AAPL", venue = null)
                )
            )
        )

        assertEquals("NSE:RELIANCE\nBSE:SBIN\nAAPL\n", csv)
        assertFalse(csv.lineSequence().first().contains("Symbol", ignoreCase = true))
    }

    @Test
    fun `exported CSV reads back as the same symbols in the same order`() {
        val document = WatchlistExportDocument(
            watchlistName = "Movers",
            symbols = listOf(
                WatchlistExportSymbol("RELIANCE", venue = "NSE"),
                WatchlistExportSymbol("SBIN", venue = "BSE"),
                WatchlistExportSymbol("BTCUSDT", venue = "BINANCE")
            )
        )

        val plan = planOf(
            text = WatchlistTransferCodec.toCsv(document),
            lookup = universeOf("RELIANCE", "BSE:SBIN", "BTCUSDT")
        )

        assertEquals(listOf("RELIANCE", "BSE:SBIN", "BTCUSDT"), plan.symbolsToAdd)
    }

    @Test
    fun `a JSON round trip preserves order, flag colours and the watchlist name`() {
        val document = WatchlistExportDocument(
            watchlistName = "F&O Focus",
            exportedAtMillis = 1_700_000_000_000L,
            symbols = listOf(
                WatchlistExportSymbol("TCS", venue = "NSE", flagColor = "RED"),
                WatchlistExportSymbol("RELIANCE", venue = "NSE", flagColor = "NONE"),
                WatchlistExportSymbol("BSE:SBIN", venue = "BSE", flagColor = "BLUE")
            )
        )

        val parsed = WatchlistTransferCodec.parse(WatchlistTransferCodec.toJson(document))
        assertEquals(WatchlistTransferFormat.JSON, parsed.format)
        assertEquals("F&O Focus", parsed.suggestedName)

        val plan = WatchlistImportPlanner.plan(
            parsed = parsed,
            existingSymbols = emptySet(),
            remainingCapacity = 250,
            lookup = universeOf("TCS", "RELIANCE", "BSE:SBIN")
        )

        assertEquals(listOf("TCS", "RELIANCE", "BSE:SBIN"), plan.symbolsToAdd)
        assertEquals(listOf("RED", "NONE", "BLUE"), plan.resolved.map { it.flagColor })
    }

    @Test
    fun `a bare JSON array of symbols imports as well as a full export document`() {
        val plan = planOf(
            text = """["NSE:RELIANCE", "TCS"]""",
            lookup = universeOf("RELIANCE", "TCS")
        )

        assertEquals(WatchlistTransferFormat.JSON, plan.format)
        assertEquals(listOf("RELIANCE", "TCS"), plan.symbolsToAdd)
        assertNull(plan.suggestedName)
    }

    @Test
    fun `JSON that is not a watchlist is reported rather than silently importing nothing`() {
        val plan = planOf(text = """{"hello":"world"}""", lookup = universeOf("RELIANCE"))

        assertTrue(plan.isEmpty)
        assertEquals(WatchlistImportRejection.NOT_A_SYMBOL, plan.rejected.single().reason)
    }

    @Test
    fun `content decides the format even when the file extension disagrees`() {
        assertEquals(
            WatchlistTransferFormat.JSON,
            WatchlistTransferCodec.detectFormat("""["RELIANCE"]""", fileNameHint = "list.csv")
        )
        assertEquals(
            WatchlistTransferFormat.CSV,
            WatchlistTransferCodec.detectFormat("RELIANCE\nTCS\n", fileNameHint = "list.json")
        )
    }

    @Test
    fun `lines past the parse limit are counted rather than quietly ignored`() {
        val text = (1..WatchlistTransferCodec.MAX_CANDIDATE_LINES + 5).joinToString("\n") { "SYM$it" }
        val parsed = WatchlistTransferCodec.parse(text)

        assertEquals(WatchlistTransferCodec.MAX_CANDIDATE_LINES, parsed.lines.size)
        assertEquals(5, parsed.skippedBeyondLimit)
    }

    @Test
    fun `the summary counts every outcome the user needs to see`() {
        val plan = planOf(
            text = "RELIANCE\nTCS\nRELIANCE\nNOPE\nINFY\n",
            lookup = universeOf("RELIANCE", "TCS", "INFY"),
            existing = setOf("TCS"),
            capacity = 1
        )

        // RELIANCE lands, TCS is already held, the second RELIANCE is a duplicate, NOPE is unknown,
        // INFY has nowhere to go because capacity was one.
        assertEquals(listOf("RELIANCE"), plan.symbolsToAdd)
        assertEquals(1, plan.duplicates.size)
        assertEquals(1, plan.alreadyInList.size)
        assertEquals(2, plan.rejected.size)
        assertEquals(5, plan.rows.size)
        assertTrue(plan.summaryLine().startsWith("1 of 5 added"))
    }

    @Test
    fun `a suggested file name is safe for the document picker`() {
        assertEquals(
            "paperpulse-f-o-focus.csv",
            WatchlistTransferCodec.suggestedFileName("F&O Focus", WatchlistTransferFormat.CSV)
        )
        assertEquals(
            "paperpulse-watchlist.json",
            WatchlistTransferCodec.suggestedFileName("   ", WatchlistTransferFormat.JSON)
        )
    }
}
