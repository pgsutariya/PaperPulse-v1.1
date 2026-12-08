package com.example.data.workspace

import android.content.Context
import android.net.Uri
import com.example.data.feed.live.AngelScripSearchResult
import com.example.data.repository.MarketDataRepository
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.watchlist.SymbolLookup
import com.example.domain.watchlist.WatchlistExportDocument
import com.example.domain.watchlist.WatchlistExportSymbol
import com.example.domain.watchlist.WatchlistImportMode
import com.example.domain.watchlist.WatchlistImportPlan
import com.example.domain.watchlist.WatchlistImportPlanner
import com.example.domain.watchlist.WatchlistTransferCodec
import com.example.domain.watchlist.WatchlistTransferFormat
import com.example.domain.workspace.WatchlistFlagColor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What an export wrote. */
data class WatchlistExportResult(
    val watchlistName: String,
    val format: WatchlistTransferFormat,
    val symbolCount: Int
)

/** What an import did, including everything it could not do. */
data class WatchlistImportResult(
    val targetWatchlistName: String,
    val mode: WatchlistImportMode,
    val plan: WatchlistImportPlan,
    val insertedCount: Int
)

/**
 * Moves watchlists between PaperPulse and a file the user picked.
 *
 * Reads and writes through the document the user chose in the system picker, so no storage
 * permission is involved and nothing is written to a hardcoded path. The parsing, normalisation and
 * reporting rules all live in [WatchlistTransferCodec] and [WatchlistImportPlanner], which are
 * pure; this class only does the I/O, the symbol resolution that needs the broker, and the Room
 * writes.
 */
@Singleton
class WatchlistTransferRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspaceRepository: WorkspaceRepository,
    private val marketDataRepository: MarketDataRepository
) {

    /** Writes [watchlistId] to [uri] in [format]. */
    suspend fun exportWatchlist(
        uri: Uri,
        watchlistId: String,
        format: WatchlistTransferFormat
    ): Result<WatchlistExportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val watchlist = workspaceRepository.getWatchlistOnce(watchlistId)
                ?: throw NoSuchElementException("Watchlist no longer exists")
            val items = workspaceRepository.getWatchlistItemsOnce(watchlistId)
            val segments = marketDataRepository.instruments.first()
                .associateBy({ it.symbol.uppercase(Locale.US) }, Instrument::segment)

            val document = WatchlistExportDocument(
                watchlistName = watchlist.name,
                exportedAtMillis = System.currentTimeMillis(),
                symbols = items.map { item ->
                    val upper = item.symbol.uppercase(Locale.US)
                    WatchlistExportSymbol(
                        // The app's own BSE symbols already read "BSE:SBIN"; the venue is written
                        // as its own field, so the prefix comes off to avoid "BSE:BSE:SBIN".
                        symbol = upper.removePrefix("BSE:"),
                        venue = venueFor(segments[upper], upper),
                        flagColor = item.flagColor.name
                    )
                }
            )

            val text = when (format) {
                WatchlistTransferFormat.CSV -> WatchlistTransferCodec.toCsv(document)
                WatchlistTransferFormat.JSON -> WatchlistTransferCodec.toJson(document)
            }

            // "wt" truncates: without it, overwriting a longer existing file leaves its tail behind
            // and the result is a corrupt watchlist file.
            context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                stream.write(text.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: throw IllegalStateException("Could not open the chosen file for writing")

            WatchlistExportResult(
                watchlistName = watchlist.name,
                format = format,
                symbolCount = document.symbols.size
            )
        }
    }

    /**
     * Reads [uri] and lands whatever resolves, either merged into [targetWatchlistId] or into a new
     * watchlist, then reports every line of the file.
     *
     * A new watchlist is created only once something has actually resolved, so a file that resolves
     * to nothing does not leave an empty list behind.
     */
    suspend fun importWatchlist(
        uri: Uri,
        mode: WatchlistImportMode,
        targetWatchlistId: String,
        newWatchlistName: String? = null
    ): Result<WatchlistImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.readBytes().toString(Charsets.UTF_8)
            } ?: throw IllegalStateException("Could not open the chosen file for reading")

            val parsed = WatchlistTransferCodec.parse(text, fileNameHint = fileNameOf(uri))

            val universe = marketDataRepository.instruments.first()
                .associateBy { it.symbol.uppercase(Locale.US) }
            val brokerResolved = resolveAgainstBroker(parsed.candidateKeys, universe.keys)

            val lookup = SymbolLookup { key ->
                universe[key]?.symbol ?: brokerResolved[key]
            }

            val targetIsNew = mode == WatchlistImportMode.CREATE_NEW_LIST
            val existingSymbols = if (targetIsNew) {
                emptySet()
            } else {
                workspaceRepository.getWatchlistItemsOnce(targetWatchlistId)
                    .map { it.symbol.uppercase(Locale.US) }
                    .toSet()
            }
            val capacity = if (targetIsNew) {
                workspaceRepository.policy.maxSymbolsPerWatchlist
            } else {
                workspaceRepository.remainingCapacity(targetWatchlistId)
            }

            val plan = WatchlistImportPlanner.plan(
                parsed = parsed,
                existingSymbols = existingSymbols,
                remainingCapacity = capacity,
                lookup = lookup
            )

            val entries = plan.resolved.map { row ->
                row.symbol to WatchlistFlagColor.fromNameOrNone(row.flagColor)
            }

            var watchlistName: String
            var inserted = 0
            if (targetIsNew) {
                if (entries.isEmpty()) {
                    watchlistName = resolveNewListName(newWatchlistName, plan, uri)
                } else {
                    val created = workspaceRepository.createWatchlist(
                        name = resolveNewListName(newWatchlistName, plan, uri)
                    ).getOrThrow()
                    watchlistName = created.name
                    inserted = workspaceRepository
                        .appendSymbolsToWatchlist(created.id, entries)
                        .getOrDefault(0)
                }
            } else {
                watchlistName = workspaceRepository.getWatchlistOnce(targetWatchlistId)?.name ?: "Watchlist"
                if (entries.isNotEmpty()) {
                    inserted = workspaceRepository
                        .appendSymbolsToWatchlist(targetWatchlistId, entries)
                        .getOrDefault(0)
                }
            }

            WatchlistImportResult(
                targetWatchlistName = watchlistName,
                mode = mode,
                plan = plan,
                insertedCount = inserted
            )
        }
    }

    /**
     * Resolves the keys the local universe does not already hold against the broker's scrip master
     * (and the public search that backs it up), adding each hit to the universe so the rest of the
     * app can price and chart it.
     *
     * One lookup per distinct key, sequentially: the scrip-master search is in-memory but the
     * public fallback is a network call, and firing 250 of those at once to import one file is not
     * a trade the user asked for. A symbol that resolves here but whose row later hits the per-list
     * cap still stays in the universe — the universe is a cache of what the app knows about, not
     * the watchlist, and having it there means "+ Symbols" can find it without another download.
     */
    private suspend fun resolveAgainstBroker(
        keys: List<String>,
        alreadyKnown: Set<String>
    ): Map<String, String> {
        val resolved = LinkedHashMap<String, String>()
        for (key in keys) {
            if (key in alreadyKnown || key in resolved) continue
            // searchLiveInstruments ignores queries shorter than two characters.
            if (key.length < 2) continue
            val hit = marketDataRepository.searchLiveInstruments(key)
                .getOrNull()
                ?.let { results -> exactMatchFor(key, results) }
                ?: continue
            val instrument = marketDataRepository.addLiveInstrument(hit).getOrNull() ?: continue
            resolved[key] = instrument.symbol
        }
        return resolved
    }

    /**
     * Picks the one result that *is* the symbol asked for.
     *
     * A fuzzy search result is not a resolution: querying "TCS" also returns every TCS option
     * contract, and importing one of those because it ranked first would be worse than reporting
     * the row as unresolved.
     */
    private fun exactMatchFor(key: String, results: List<AngelScripSearchResult>): AngelScripSearchResult? =
        results.firstOrNull { it.symbol.equals(key, ignoreCase = true) }
            ?: results.firstOrNull { it.tradingSymbol.equals(key, ignoreCase = true) }
            ?: results.firstOrNull { it.tradingSymbol.equals("$key-EQ", ignoreCase = true) }

    private fun resolveNewListName(
        requested: String?,
        plan: WatchlistImportPlan,
        uri: Uri
    ): String {
        val candidates = listOfNotNull(
            requested?.trim(),
            plan.suggestedName?.trim(),
            fileNameOf(uri)?.substringBeforeLast('.')?.trim()
        )
        return candidates.firstOrNull { it.isNotEmpty() }?.take(40) ?: "Imported List"
    }

    /**
     * Venue to write into an export, or null when the app cannot name one honestly.
     *
     * US equities are split across NASDAQ and NYSE and the app does not track which, and forex
     * pairs have no venue at all. A bare ticker imports fine on every platform worth exporting to;
     * a guessed prefix imports as the wrong instrument or as nothing.
     */
    private fun venueFor(segment: MarketSegment?, symbol: String): String? = when (segment) {
        MarketSegment.NSE -> "NSE"
        MarketSegment.BSE -> "BSE"
        MarketSegment.MCX -> "MCX"
        MarketSegment.CRYPTO -> "BINANCE"
        MarketSegment.US_STOCK, MarketSegment.FOREX -> null
        // Not in the local universe: fall back to whatever prefix the symbol itself carries.
        null -> if (symbol.startsWith("BSE:")) "BSE" else null
    }

    /** Best-effort display name of the picked document, used only for naming and format hints. */
    private fun fileNameOf(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: uri.lastPathSegment
    }.getOrNull()
}
