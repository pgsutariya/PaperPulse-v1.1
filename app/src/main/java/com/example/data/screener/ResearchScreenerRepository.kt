package com.example.data.screener

import android.content.Context
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.PublicInstrumentSearchClient
import com.example.data.repository.MarketDataRepository
import com.example.domain.model.MarketSegment
import com.example.domain.screener.AmfiRankEntry
import com.example.domain.screener.DividendEntry
import com.example.domain.screener.InvestmentHorizon
import com.example.domain.screener.LionResearchEntry
import com.example.domain.screener.ScreenerConfig
import com.example.domain.screener.ScreenerCsvParser
import com.example.domain.screener.ScreenerStockInput
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Strictly read-only, isolated repository for the Fundamental & Dividend Research Screener.
 *
 * - Stores editable CSV/JSON overrides in app-private filesDir/screener/.
 * - Stores manual per-stock risk notes in SharedPreferences("research_screener_prefs").
 * - Zero Room schema changes, zero network scraping, zero dependencies on signals/orders/alerts.
 */
@Singleton
class ResearchScreenerRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val marketDataRepository: MarketDataRepository
) {
    /** Read-only check: true only when the live broker WebSocket/feed is connected. */
    fun isBrokerConnected(): Boolean =
        marketDataRepository.liveConnectionStatus.value == LiveConnectionStatus.CONNECTED

    /**
     * Free public API fallback (Yahoo Finance v8 chart, 1Y range) used when broker feed is not
     * connected. Never modifies trading state or broker credentials.
     */
    suspend fun fetchFreeApiQuote(symbol: String): PublicInstrumentSearchClient.FreePublicQuoteData? {
        val yahooSym = PublicInstrumentSearchClient.resolveYahooSymbolForAppSymbol(symbol, MarketSegment.NSE)
        return PublicInstrumentSearchClient.fetchPublicQuoteWith1yChange(yahooSym)
    }

    /**
     * Fetches Nifty 50 (^NSEI) 1Y daily bars once per refresh so the read-only RS-line and Darvas
     * Box scanners can compute genuine relative strength without scraping any website.
     */
    suspend fun fetchBenchmarkDailyBars(): List<com.example.domain.screener.DailyOhlcvBar> {
        return PublicInstrumentSearchClient.fetchPublicQuoteWith1yChange("^NSEI")
            ?.dailyBars
            .orEmpty()
    }
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val overrideDir: File by lazy {
        File(context.filesDir, "screener").apply { mkdirs() }
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun loadConfig(): ScreenerConfig {
        val raw = readTextWithOverride(CONFIG_FILE)
        return runCatching { json.decodeFromString<ScreenerConfig>(raw) }
            .getOrElse { ScreenerConfig() }
    }

    fun saveConfig(config: ScreenerConfig) {
        val encoded = json.encodeToString(config)
        File(overrideDir, CONFIG_FILE).writeText(encoded)
    }

    fun resetConfigToDefault(): ScreenerConfig {
        File(overrideDir, CONFIG_FILE).delete()
        return loadConfig()
    }

    fun loadAmfiRanks(): Map<String, AmfiRankEntry> =
        ScreenerCsvParser.parseAmfiRanks(readTextWithOverride(AMFI_FILE))

    fun saveAmfiRanksCsv(csvText: String): Result<Int> = runCatching {
        val parsed = ScreenerCsvParser.parseAmfiRanks(csvText)
        require(parsed.isNotEmpty()) { "No valid AMFI rank rows found (expected symbol,amfi_rank,...)" }
        File(overrideDir, AMFI_FILE).writeText(csvText)
        parsed.size
    }

    fun loadFundamentals(): List<ScreenerStockInput> =
        ScreenerCsvParser.parseFundamentals(readTextWithOverride(FUNDAMENTALS_FILE))

    fun saveFundamentalsCsv(csvText: String): Result<Int> = runCatching {
        val parsed = ScreenerCsvParser.parseFundamentals(csvText)
        require(parsed.isNotEmpty()) { "No valid stock rows found (expected header starting with symbol,...)" }
        File(overrideDir, FUNDAMENTALS_FILE).writeText(csvText)
        parsed.size
    }

    fun loadDividends(): List<DividendEntry> =
        ScreenerCsvParser.parseDividends(readTextWithOverride(DIVIDENDS_FILE))

    fun saveDividendsCsv(csvText: String): Result<Int> = runCatching {
        val parsed = ScreenerCsvParser.parseDividends(csvText)
        require(parsed.isNotEmpty()) { "No valid dividend rows found (expected symbol,ex_date,dps,type,source,data_date)" }
        File(overrideDir, DIVIDENDS_FILE).writeText(csvText)
        parsed.size
    }

    fun loadRiskNotes(): Map<String, String> {
        val raw = prefs.all
        val out = LinkedHashMap<String, String>()
        for ((k, v) in raw) {
            if (k.startsWith(RISK_NOTE_PREFIX) && v is String && v.isNotBlank()) {
                out[k.removePrefix(RISK_NOTE_PREFIX)] = v
            }
        }
        return out
    }

    fun saveRiskNote(symbol: String, note: String) {
        val key = RISK_NOTE_PREFIX + symbol.trim().uppercase()
        val trimmed = note.trim()
        prefs.edit().apply {
            if (trimmed.isEmpty()) remove(key) else putString(key, trimmed)
        }.apply()
    }

    fun loadLionHorizon(): InvestmentHorizon =
        InvestmentHorizon.fromStorageKey(prefs.getString(LION_HORIZON_KEY, null))

    fun saveLionHorizon(horizon: InvestmentHorizon) {
        prefs.edit().putString(LION_HORIZON_KEY, horizon.name).apply()
    }

    fun loadLionResearchEntries(): List<LionResearchEntry> {
        val file = File(overrideDir, LION_JOURNAL_FILE)
        if (!file.exists() || !file.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<List<LionResearchEntry>>(file.readText())
        }.getOrElse { emptyList() }
    }

    fun saveLionResearchEntries(entries: List<LionResearchEntry>) {
        val encoded = json.encodeToString(entries)
        File(overrideDir, LION_JOURNAL_FILE).writeText(encoded)
    }

    fun loadSwingHorizon(): InvestmentHorizon {
        val raw = prefs.getString(SWING_HORIZON_KEY, null)
        return if (raw.isNullOrBlank()) InvestmentHorizon.SWING else InvestmentHorizon.fromStorageKey(raw)
    }

    fun saveSwingHorizon(horizon: InvestmentHorizon) {
        prefs.edit().putString(SWING_HORIZON_KEY, horizon.name).apply()
    }

    fun loadSwingSignalEntries(): List<LionResearchEntry> {
        val file = File(overrideDir, SWING_JOURNAL_FILE)
        if (!file.exists() || !file.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<List<LionResearchEntry>>(file.readText())
        }.getOrElse { emptyList() }
    }

    fun saveSwingSignalEntries(entries: List<LionResearchEntry>) {
        val encoded = json.encodeToString(entries)
        File(overrideDir, SWING_JOURNAL_FILE).writeText(encoded)
    }

    fun getOverrideStatus(): Map<String, Boolean> = mapOf(
        AMFI_FILE to File(overrideDir, AMFI_FILE).exists(),
        FUNDAMENTALS_FILE to File(overrideDir, FUNDAMENTALS_FILE).exists(),
        DIVIDENDS_FILE to File(overrideDir, DIVIDENDS_FILE).exists(),
        CONFIG_FILE to File(overrideDir, CONFIG_FILE).exists()
    )

    private fun readTextWithOverride(fileName: String): String {
        val override = File(overrideDir, fileName)
        if (override.exists() && override.isFile) {
            return runCatching { override.readText() }.getOrElse { "" }
        }
        return runCatching {
            context.assets.open("screener/$fileName").bufferedReader().use { it.readText() }
        }.getOrElse { "" }
    }

    companion object {
        const val AMFI_FILE = "amfi_ranks.csv"
        const val FUNDAMENTALS_FILE = "fundamentals.csv"
        const val DIVIDENDS_FILE = "dividends.csv"
        const val CONFIG_FILE = "screener_thresholds.json"
        const val LION_JOURNAL_FILE = "lion_research_journal.json"
        const val SWING_JOURNAL_FILE = "swing_scanner_journal.json"
        private const val PREFS_NAME = "research_screener_prefs"
        private const val RISK_NOTE_PREFIX = "risk_note_"
        private const val LION_HORIZON_KEY = "lion_selected_horizon"
        private const val SWING_HORIZON_KEY = "swing_selected_horizon"
    }
}
