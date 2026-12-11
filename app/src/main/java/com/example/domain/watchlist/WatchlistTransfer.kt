package com.example.domain.watchlist

import com.example.domain.model.SymbolNormalizer
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Pure-Kotlin watchlist import/export: file parsing, symbol normalisation, duplicate and capacity
 * handling, and the report that says what landed and what did not.
 *
 * Everything here is deliberately free of Android and of Room so the whole of it is unit-testable.
 * Reading and writing the document the user picked, resolving a symbol against the broker's scrip
 * master, and the Room writes all live in `WatchlistTransferRepository`, which drives this file.
 *
 * Two formats, for two different jobs:
 * - **CSV** is the interop format. Every charting platform speaks it, so it is what gets a
 *   watchlist out of PaperPulse and into TradingView (or back). It carries symbols and nothing
 *   else: flag colours and list membership are lost.
 * - **JSON** is PaperPulse's own format and round-trips losslessly, including flag colours and
 *   symbol order.
 */

/** The two file formats a watchlist can be written as or read from. */
enum class WatchlistTransferFormat(
    val label: String,
    val mimeType: String,
    val fileExtension: String
) {
    CSV("CSV", "text/csv", "csv"),
    JSON("PaperPulse JSON", "application/json", "json")
}

/**
 * Where an import lands. Chosen explicitly in the UI before the file picker opens, because the
 * two outcomes are not recoverable from one another: merging 60 names into a curated list cannot be
 * undone by hand in any reasonable time.
 */
enum class WatchlistImportMode(val label: String) {
    MERGE_INTO_ACTIVE("Add to the current watchlist"),
    CREATE_NEW_LIST("Create a new watchlist")
}

/** One symbol inside an exported watchlist. */
@Serializable
data class WatchlistExportSymbol(
    val symbol: String,
    /** Exchange the symbol trades on, when the app can name one honestly; null otherwise. */
    val venue: String? = null,
    val flagColor: String = "NONE"
)

/**
 * A whole exported watchlist. The order of [symbols] *is* the watchlist order — there is no
 * separate position field, so there is only one thing to get right on the way back in.
 */
@Serializable
data class WatchlistExportDocument(
    val formatVersion: Int = WatchlistTransferCodec.FORMAT_VERSION,
    val app: String = "PaperPulse",
    val watchlistName: String,
    val exportedAtMillis: Long = 0L,
    val symbols: List<WatchlistExportSymbol>
)

/** One line of an import file, after parsing but before resolution against the instrument universe. */
sealed interface ParsedTransferLine {
    /** 1-based line number for CSV; 1-based position within `symbols` for JSON. */
    val lineNumber: Int
    val rawText: String

    /** A line that looks like a symbol and is worth resolving. */
    data class Candidate(
        override val lineNumber: Int,
        override val rawText: String,
        val symbol: String,
        val venue: String?,
        val flagColor: String? = null
    ) : ParsedTransferLine {
        /**
         * App symbols to try, most specific first.
         *
         * The app writes BSE cash symbols as `BSE:SBIN` but NSE cash symbols bare, so a row that
         * names BSE has to be tried in prefixed form first and bare second (the same ticker may
         * exist on both exchanges). An unqualified row is only tried bare: guessing an exchange for
         * the user is how an import quietly lands the wrong instrument.
         */
        val lookupKeys: List<String>
            get() = when (venue) {
                "BSE", "BFO" -> listOf("BSE:$symbol", symbol)
                else -> listOf(symbol)
            }
    }

    /** A line that is not a symbol at all — a stray description, a URL, a mangled row. */
    data class Unreadable(
        override val lineNumber: Int,
        override val rawText: String,
        val detail: String
    ) : ParsedTransferLine
}

/** The result of parsing an import file, before anything is resolved or written. */
data class ParsedWatchlistFile(
    val format: WatchlistTransferFormat,
    /** Watchlist name carried by the file itself (JSON only), for naming a newly created list. */
    val suggestedName: String?,
    val lines: List<ParsedTransferLine>,
    /** Blank lines, comments and a header row: not failures, so they are counted, not reported. */
    val ignoredLineCount: Int,
    /** Lines past [WatchlistTransferCodec.MAX_CANDIDATE_LINES], which were not parsed at all. */
    val skippedBeyondLimit: Int = 0
) {
    /** Distinct lookup keys in file order, for resolving each one against the broker exactly once. */
    val candidateKeys: List<String>
        get() = lines.filterIsInstance<ParsedTransferLine.Candidate>()
            .flatMap { it.lookupKeys }
            .distinct()
}

/** Why a row did not make it into the watchlist. */
enum class WatchlistImportRejection(val label: String) {
    NOT_A_SYMBOL("not a symbol"),
    UNKNOWN_SYMBOL("no match in the instrument universe or the broker's scrip master"),
    LIST_FULL("watchlist is full")
}

/** What one parsed line turned into. Every line ends up as exactly one of these. */
sealed interface WatchlistImportRow {
    val lineNumber: Int
    val rawText: String

    /** Resolved to an app symbol and queued for insertion. */
    data class Resolved(
        override val lineNumber: Int,
        override val rawText: String,
        val symbol: String,
        val flagColor: String? = null
    ) : WatchlistImportRow

    /** The same symbol appeared earlier in the same file. */
    data class DuplicateInFile(
        override val lineNumber: Int,
        override val rawText: String,
        val symbol: String
    ) : WatchlistImportRow

    /** Resolved fine, but the target watchlist already holds it. */
    data class AlreadyInList(
        override val lineNumber: Int,
        override val rawText: String,
        val symbol: String
    ) : WatchlistImportRow

    /** Did not land, with the reason the user needs to see. */
    data class Rejected(
        override val lineNumber: Int,
        override val rawText: String,
        val reason: WatchlistImportRejection,
        val detail: String = ""
    ) : WatchlistImportRow
}

/**
 * The full outcome of an import, line by line.
 *
 * Every line of the file is accounted for, because the alternative — dropping what did not resolve —
 * makes a 60-name import that landed 41 names look like it worked.
 */
data class WatchlistImportPlan(
    val format: WatchlistTransferFormat,
    val suggestedName: String?,
    val rows: List<WatchlistImportRow>,
    val ignoredLineCount: Int,
    val skippedBeyondLimit: Int = 0
) {
    val resolved: List<WatchlistImportRow.Resolved>
        get() = rows.filterIsInstance<WatchlistImportRow.Resolved>()

    val duplicates: List<WatchlistImportRow.DuplicateInFile>
        get() = rows.filterIsInstance<WatchlistImportRow.DuplicateInFile>()

    val alreadyInList: List<WatchlistImportRow.AlreadyInList>
        get() = rows.filterIsInstance<WatchlistImportRow.AlreadyInList>()

    val rejected: List<WatchlistImportRow.Rejected>
        get() = rows.filterIsInstance<WatchlistImportRow.Rejected>()

    /** Symbols to insert, in file order. */
    val symbolsToAdd: List<String>
        get() = resolved.map { it.symbol }

    /** True when the file produced nothing at all to add. */
    val isEmpty: Boolean
        get() = resolved.isEmpty()

    /** One line the UI can show as a headline, e.g. `41 of 60 added · 12 unresolved · 7 duplicates`. */
    fun summaryLine(): String {
        val considered = rows.size
        val parts = mutableListOf("${resolved.size} of $considered added")
        if (rejected.isNotEmpty()) parts += "${rejected.size} failed"
        if (duplicates.isNotEmpty()) parts += "${duplicates.size} duplicate"
        if (alreadyInList.isNotEmpty()) parts += "${alreadyInList.size} already in list"
        if (skippedBeyondLimit > 0) parts += "$skippedBeyondLimit beyond the ${WatchlistTransferCodec.MAX_CANDIDATE_LINES}-line limit"
        return parts.joinToString(" · ")
    }
}

/** Resolves a lookup key (see [ParsedTransferLine.Candidate.lookupKeys]) to an app symbol. */
fun interface SymbolLookup {
    fun resolve(key: String): String?
}

/** Reads and writes watchlist transfer files. */
object WatchlistTransferCodec {

    const val FORMAT_VERSION: Int = 1

    /**
     * Upper bound on parsed symbol lines. Import resolves unknown symbols against the broker one at
     * a time, so an accidentally picked 50,000-line file would otherwise turn into 50,000 lookups.
     * Lines past the cap are counted and reported rather than silently ignored.
     */
    const val MAX_CANDIDATE_LINES: Int = 1_000

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    /** What a symbol may look like once normalised. Wide enough for `M&M`, `BAJAJ-AUTO`, `BRK.B`. */
    private val SYMBOL_SHAPE = Regex("^[A-Z0-9][A-Z0-9&._/-]{0,39}$")

    /** First-column values that mean "this row is a header", not "this row is a ticker". */
    private val HEADER_TOKENS: Set<String> = setOf(
        "SYMBOL", "SYMBOLS", "TICKER", "TICKERS", "SCRIP", "SCRIPS",
        "INSTRUMENT", "INSTRUMENTS", "NAME", "STOCK", "SECURITY"
    )

    /**
     * Renders a watchlist as CSV: one `EXCHANGE:SYMBOL` per line, **no header row**.
     *
     * No header on purpose. The platforms that consume a CSV watchlist — TradingView in
     * particular — treat every line as a ticker, so a `Symbol` header row is imported as a bogus
     * instrument. Our own parser detects and skips a header, so a file that came from a spreadsheet
     * still reads fine; we just do not create the problem on the way out.
     */
    fun toCsv(document: WatchlistExportDocument): String {
        if (document.symbols.isEmpty()) return ""
        return document.symbols.joinToString(separator = "\n", postfix = "\n") { entry ->
            if (entry.venue.isNullOrBlank()) entry.symbol else "${entry.venue}:${entry.symbol}"
        }
    }

    /** Renders a watchlist as PaperPulse JSON, which round-trips flag colours and order. */
    fun toJson(document: WatchlistExportDocument): String = json.encodeToString(document)

    /** Suggests a file name for the document picker, e.g. `paperpulse-nifty-movers.csv`. */
    fun suggestedFileName(watchlistName: String, format: WatchlistTransferFormat): String {
        val slug = watchlistName.trim().lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "watchlist" }
            .take(40)
        return "paperpulse-$slug.${format.fileExtension}"
    }

    /**
     * Picks a format from the file's own content, falling back to [fileNameHint] only when the
     * content says nothing. Content wins: a JSON watchlist saved as `.csv` should still import.
     */
    fun detectFormat(text: String, fileNameHint: String? = null): WatchlistTransferFormat {
        val head = text.trimStart().firstOrNull()
        return when {
            head == '{' || head == '[' -> WatchlistTransferFormat.JSON
            head != null -> WatchlistTransferFormat.CSV
            fileNameHint?.lowercase(Locale.US)?.endsWith(".json") == true -> WatchlistTransferFormat.JSON
            else -> WatchlistTransferFormat.CSV
        }
    }

    /** Parses [text] as whichever format it looks like. */
    fun parse(text: String, fileNameHint: String? = null): ParsedWatchlistFile =
        when (detectFormat(text, fileNameHint)) {
            WatchlistTransferFormat.JSON -> parseJson(text)
            WatchlistTransferFormat.CSV -> parseCsv(text)
        }

    private fun parseCsv(text: String): ParsedWatchlistFile {
        val rawLines = text.split("\r\n", "\r", "\n")
        // A file ending in a newline is not a file with a blank last line; dropping that artifact
        // keeps the ignored-line count equal to what the user can actually see in the file.
        val lines = if (rawLines.size > 1 && rawLines.last().isEmpty()) rawLines.dropLast(1) else rawLines
        val parsed = mutableListOf<ParsedTransferLine>()
        var ignored = 0
        var skipped = 0
        var sawFirstDataRow = false

        lines.forEachIndexed { index, rawLine ->
            val lineNumber = index + 1
            val line = rawLine.removePrefix("\uFEFF").trim()
            if (line.isEmpty()) {
                ignored++
                return@forEachIndexed
            }
            // Our own exports never write comments, but hand-edited files and other tools do.
            if (line.startsWith("#") || line.startsWith("//") || line.startsWith(";")) {
                ignored++
                return@forEachIndexed
            }
            if (parsed.size >= MAX_CANDIDATE_LINES) {
                skipped++
                return@forEachIndexed
            }

            val fields = splitCsvFields(line)
            val first = fields.firstOrNull()?.trim().orEmpty()
            if (first.isEmpty()) {
                ignored++
                return@forEachIndexed
            }
            if (!sawFirstDataRow && first.uppercase(Locale.US) in HEADER_TOKENS) {
                sawFirstDataRow = true
                ignored++
                return@forEachIndexed
            }
            sawFirstDataRow = true

            val split = SymbolNormalizer.splitVenue(first)
            // A second column naming a venue we recognise fills in an unqualified symbol. Anything
            // else in that column (a company name, a price) is left alone rather than guessed at.
            val columnVenue = fields.getOrNull(1)?.trim()?.uppercase(Locale.US)
                ?.takeIf { it in SymbolNormalizer.KNOWN_VENUES }
            val venue = split.venue ?: columnVenue

            parsed += if (SYMBOL_SHAPE.matches(split.symbol)) {
                ParsedTransferLine.Candidate(
                    lineNumber = lineNumber,
                    rawText = line,
                    symbol = split.symbol,
                    venue = venue
                )
            } else {
                ParsedTransferLine.Unreadable(
                    lineNumber = lineNumber,
                    rawText = line,
                    detail = "\"${first.take(40)}\" is not a symbol"
                )
            }
        }

        return ParsedWatchlistFile(
            format = WatchlistTransferFormat.CSV,
            suggestedName = null,
            lines = parsed,
            ignoredLineCount = ignored,
            skippedBeyondLimit = skipped
        )
    }

    /**
     * Splits one CSV row, honouring double-quoted fields so that a quoted company name containing
     * a comma does not shift the symbol column.
     */
    private fun splitCsvFields(line: String): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                (ch == ',' || ch == '\t' || ch == ';') && !inQuotes -> {
                    fields += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        fields += current.toString()
        return fields
    }

    private fun parseJson(text: String): ParsedWatchlistFile {
        val document = runCatching { json.decodeFromString<WatchlistExportDocument>(text) }.getOrNull()
        // A bare array of symbol strings is what a hand-written or script-generated file looks like.
        val entries = document?.symbols
            ?: runCatching { json.decodeFromString(ListSerializer(String.serializer()), text) }
                .getOrNull()
                ?.map { WatchlistExportSymbol(symbol = it) }

        if (entries == null) {
            return ParsedWatchlistFile(
                format = WatchlistTransferFormat.JSON,
                suggestedName = null,
                lines = listOf(
                    ParsedTransferLine.Unreadable(
                        lineNumber = 1,
                        rawText = text.trim().take(60),
                        detail = "file is not a PaperPulse watchlist export"
                    )
                ),
                ignoredLineCount = 0
            )
        }

        val parsed = mutableListOf<ParsedTransferLine>()
        var ignored = 0
        var skipped = 0
        entries.forEachIndexed { index, entry ->
            val position = index + 1
            val raw = entry.symbol.trim()
            if (raw.isEmpty()) {
                ignored++
                return@forEachIndexed
            }
            if (parsed.size >= MAX_CANDIDATE_LINES) {
                skipped++
                return@forEachIndexed
            }
            val split = SymbolNormalizer.splitVenue(raw)
            parsed += if (SYMBOL_SHAPE.matches(split.symbol)) {
                ParsedTransferLine.Candidate(
                    lineNumber = position,
                    rawText = raw,
                    symbol = split.symbol,
                    venue = split.venue ?: entry.venue?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() },
                    flagColor = entry.flagColor.takeIf { it.isNotBlank() }
                )
            } else {
                ParsedTransferLine.Unreadable(
                    lineNumber = position,
                    rawText = raw,
                    detail = "\"${raw.take(40)}\" is not a symbol"
                )
            }
        }

        return ParsedWatchlistFile(
            format = WatchlistTransferFormat.JSON,
            suggestedName = document?.watchlistName?.trim()?.takeIf { it.isNotEmpty() },
            lines = parsed,
            ignoredLineCount = ignored,
            skippedBeyondLimit = skipped
        )
    }
}

/** Turns a parsed file plus a resolver into the line-by-line plan the UI reports. */
object WatchlistImportPlanner {

    /**
     * Builds the import plan.
     *
     * [existingSymbols] are the symbols the target watchlist already holds (empty for a new list)
     * and [remainingCapacity] is how many more it can take. Both are compared case-insensitively
     * and the plan emits the app's own canonical casing, which is upper case throughout.
     */
    fun plan(
        parsed: ParsedWatchlistFile,
        existingSymbols: Set<String>,
        remainingCapacity: Int,
        lookup: SymbolLookup
    ): WatchlistImportPlan {
        val alreadyHeld = existingSymbols.map { it.uppercase(Locale.US) }.toSet()
        val acceptedSoFar = LinkedHashSet<String>()
        var addedCount = 0

        val rows = parsed.lines.map { line ->
            when (line) {
                is ParsedTransferLine.Unreadable -> WatchlistImportRow.Rejected(
                    lineNumber = line.lineNumber,
                    rawText = line.rawText,
                    reason = WatchlistImportRejection.NOT_A_SYMBOL,
                    detail = line.detail
                )

                is ParsedTransferLine.Candidate -> {
                    val resolvedSymbol = line.lookupKeys.firstNotNullOfOrNull { lookup.resolve(it) }
                    val canonical = resolvedSymbol?.uppercase(Locale.US)
                    when {
                        canonical == null -> WatchlistImportRow.Rejected(
                            lineNumber = line.lineNumber,
                            rawText = line.rawText,
                            reason = WatchlistImportRejection.UNKNOWN_SYMBOL,
                            detail = line.lookupKeys.joinToString(" or ") { "\"$it\"" }
                        )

                        // Checked before capacity so a repeated name never costs a free slot.
                        !acceptedSoFar.add(canonical) -> WatchlistImportRow.DuplicateInFile(
                            lineNumber = line.lineNumber,
                            rawText = line.rawText,
                            symbol = canonical
                        )

                        canonical in alreadyHeld -> WatchlistImportRow.AlreadyInList(
                            lineNumber = line.lineNumber,
                            rawText = line.rawText,
                            symbol = canonical
                        )

                        addedCount >= remainingCapacity -> WatchlistImportRow.Rejected(
                            lineNumber = line.lineNumber,
                            rawText = line.rawText,
                            reason = WatchlistImportRejection.LIST_FULL,
                            detail = canonical
                        )

                        else -> {
                            addedCount++
                            WatchlistImportRow.Resolved(
                                lineNumber = line.lineNumber,
                                rawText = line.rawText,
                                symbol = canonical,
                                flagColor = line.flagColor
                            )
                        }
                    }
                }
            }
        }

        return WatchlistImportPlan(
            format = parsed.format,
            suggestedName = parsed.suggestedName,
            rows = rows,
            ignoredLineCount = parsed.ignoredLineCount,
            skippedBeyondLimit = parsed.skippedBeyondLimit
        )
    }
}
