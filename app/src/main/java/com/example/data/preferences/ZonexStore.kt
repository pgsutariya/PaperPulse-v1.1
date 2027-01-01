package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.zonex.ZonexFavouriteSnapshot
import com.example.domain.zonex.ZonexLanguage
import com.example.domain.zonex.ZonexPullbackAlertConfig
import com.example.domain.zonex.ZonexRuleParams
import com.example.domain.zonex.ZonexSavedScan
import com.example.domain.zonex.ZonexTimeframe
import com.example.domain.zonex.ZonexWatchlist
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.zonexDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "zonex_scanner_prefs"
)

data class ZonexPersistedState(
    val language: ZonexLanguage = ZonexLanguage.BOTH,
    val uiGuideEnabled: Boolean = false,
    val lastWatchlist: ZonexWatchlist = ZonexWatchlist.NIFTY_50,
    val lastTimeframe: ZonexTimeframe = ZonexTimeframe.D1,
    val closedCandleOnly: Boolean = true,
    val customRulesByScanner: Map<Int, ZonexRuleParams> = emptyMap(),
    val savedScans: List<ZonexSavedScan> = emptyList(),
    val favouriteSnapshots: List<ZonexFavouriteSnapshot> = emptyList(),
    val favouriteScannerIds: Set<Int> = emptySet(),
    val pullbackAlertConfig: ZonexPullbackAlertConfig = ZonexPullbackAlertConfig(),
    val customCsvSymbols: List<String> = emptyList()
)

@Singleton
class ZonexStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val keyLang = stringPreferencesKey("zonex_lang")
    private val keyUiGuide = booleanPreferencesKey("zonex_ui_guide")
    private val keyLastWl = stringPreferencesKey("zonex_last_wl")
    private val keyLastTf = stringPreferencesKey("zonex_last_tf")
    private val keyClosedOnly = booleanPreferencesKey("zonex_closed_only")
    private val keyCustomRules = stringPreferencesKey("zonex_custom_rules_json")
    private val keySavedScans = stringPreferencesKey("zonex_saved_scans_json")
    private val keyFavs = stringPreferencesKey("zonex_fav_snapshots_json")
    private val keyFavScannerIds = stringPreferencesKey("zonex_fav_scanner_ids_json")
    private val keyPbAlert = stringPreferencesKey("zonex_pullback_alert_json")
    private val keyCustomCsv = stringPreferencesKey("zonex_custom_csv_json")

    val stateFlow: Flow<ZonexPersistedState> = context.zonexDataStore.data.map { prefs ->
        val lang = prefs[keyLang]?.let { runCatching { ZonexLanguage.valueOf(it) }.getOrNull() }
            ?: ZonexLanguage.BOTH
        val wl = prefs[keyLastWl]?.let { runCatching { ZonexWatchlist.valueOf(it) }.getOrNull() }
            ?: ZonexWatchlist.NIFTY_50
        val tf = prefs[keyLastTf]?.let { runCatching { ZonexTimeframe.valueOf(it) }.getOrNull() }
            ?: ZonexTimeframe.D1
        val customMap = prefs[keyCustomRules]?.let { raw ->
            runCatching { json.decodeFromString<Map<Int, ZonexRuleParams>>(raw) }.getOrNull()
        } ?: emptyMap()
        val saved = prefs[keySavedScans]?.let { raw ->
            runCatching { json.decodeFromString<List<ZonexSavedScan>>(raw) }.getOrNull()
        } ?: defaultSeededSavedScans()
        val favs = prefs[keyFavs]?.let { raw ->
            runCatching { json.decodeFromString<List<ZonexFavouriteSnapshot>>(raw) }.getOrNull()
        } ?: emptyList()
        val favIds = prefs[keyFavScannerIds]?.let { raw ->
            runCatching { json.decodeFromString<Set<Int>>(raw) }.getOrNull()
        } ?: emptySet()
        val pbAlert = prefs[keyPbAlert]?.let { raw ->
            runCatching { json.decodeFromString<ZonexPullbackAlertConfig>(raw) }.getOrNull()
        } ?: ZonexPullbackAlertConfig()
        val csvSyms = prefs[keyCustomCsv]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        } ?: emptyList()

        ZonexPersistedState(
            language = lang,
            uiGuideEnabled = prefs[keyUiGuide] ?: false,
            lastWatchlist = wl,
            lastTimeframe = tf,
            closedCandleOnly = prefs[keyClosedOnly] ?: true,
            customRulesByScanner = customMap,
            savedScans = saved,
            favouriteSnapshots = favs,
            favouriteScannerIds = favIds,
            pullbackAlertConfig = pbAlert,
            customCsvSymbols = csvSyms
        )
    }

    suspend fun setLanguage(language: ZonexLanguage) {
        context.zonexDataStore.edit { it[keyLang] = language.name }
    }

    suspend fun setUiGuideEnabled(enabled: Boolean) {
        context.zonexDataStore.edit { it[keyUiGuide] = enabled }
    }

    suspend fun saveLastSelection(wl: ZonexWatchlist, tf: ZonexTimeframe, closedOnly: Boolean) {
        context.zonexDataStore.edit {
            it[keyLastWl] = wl.name
            it[keyLastTf] = tf.name
            it[keyClosedOnly] = closedOnly
        }
    }

    suspend fun saveCustomRule(scannerId: Int, params: ZonexRuleParams) {
        context.zonexDataStore.edit { prefs ->
            val current = prefs[keyCustomRules]?.let { raw ->
                runCatching { json.decodeFromString<Map<Int, ZonexRuleParams>>(raw) }.getOrNull()
            } ?: emptyMap()
            prefs[keyCustomRules] = json.encodeToString(current + (scannerId to params))
        }
    }

    suspend fun upsertSavedScan(scan: ZonexSavedScan) {
        context.zonexDataStore.edit { prefs ->
            val current = prefs[keySavedScans]?.let { raw ->
                runCatching { json.decodeFromString<List<ZonexSavedScan>>(raw) }.getOrNull()
            } ?: defaultSeededSavedScans()
            val updated = current.filterNot { it.id == scan.id } + scan
            prefs[keySavedScans] = json.encodeToString(updated.sortedBy { it.displayName.lowercase() })
        }
    }

    suspend fun deleteSavedScan(id: String) {
        context.zonexDataStore.edit { prefs ->
            val current = prefs[keySavedScans]?.let { raw ->
                runCatching { json.decodeFromString<List<ZonexSavedScan>>(raw) }.getOrNull()
            } ?: defaultSeededSavedScans()
            prefs[keySavedScans] = json.encodeToString(current.filterNot { it.id == id })
        }
    }

    suspend fun toggleFavourite(snapshot: ZonexFavouriteSnapshot) {
        context.zonexDataStore.edit { prefs ->
            val current = prefs[keyFavs]?.let { raw ->
                runCatching { json.decodeFromString<List<ZonexFavouriteSnapshot>>(raw) }.getOrNull()
            } ?: emptyList()
            val exists = current.any { it.result.id == snapshot.result.id }
            val updated = if (exists) current.filterNot { it.result.id == snapshot.result.id }
            else listOf(snapshot) + current
            prefs[keyFavs] = json.encodeToString(updated.take(150))
        }
    }

    suspend fun removeFavourite(id: String) {
        context.zonexDataStore.edit { prefs ->
            val current = prefs[keyFavs]?.let { raw ->
                runCatching { json.decodeFromString<List<ZonexFavouriteSnapshot>>(raw) }.getOrNull()
            } ?: emptyList()
            prefs[keyFavs] = json.encodeToString(current.filterNot { it.id == id })
        }
    }

    suspend fun toggleFavouriteScanner(scannerId: Int) {
        context.zonexDataStore.edit { prefs ->
            val current = prefs[keyFavScannerIds]?.let { raw ->
                runCatching { json.decodeFromString<Set<Int>>(raw) }.getOrNull()
            } ?: emptySet()
            val updated = if (scannerId in current) current - scannerId else current + scannerId
            prefs[keyFavScannerIds] = json.encodeToString(updated)
        }
    }

    suspend fun savePullbackAlertConfig(cfg: ZonexPullbackAlertConfig) {
        context.zonexDataStore.edit { prefs ->
            prefs[keyPbAlert] = json.encodeToString(cfg)
        }
    }

    suspend fun saveCustomCsvSymbols(symbols: List<String>) {
        val clean = symbols.map { it.trim().uppercase() }
            .filter { it.isNotEmpty() && it.length <= 24 }
            .distinct()
            .take(500)
        context.zonexDataStore.edit { prefs ->
            prefs[keyCustomCsv] = json.encodeToString(clean)
        }
    }

    private fun defaultSeededSavedScans(): List<ZonexSavedScan> = listOf(
        ZonexSavedScan(
            id = "seed_ema_pb_1d",
            displayName = "EMA Pullback — Daily",
            scannerId = 9,
            timeframe = ZonexTimeframe.D1,
            watchlist = ZonexWatchlist.NIFTY_50,
            preset = com.example.domain.zonex.ZonexPreset.MODERATE,
            createdAtMillis = 0L
        ),
        ZonexSavedScan(
            id = "seed_vcp_1d",
            displayName = "VCP Tight Base — Daily",
            scannerId = 23,
            timeframe = ZonexTimeframe.D1,
            watchlist = ZonexWatchlist.NIFTY_50,
            preset = com.example.domain.zonex.ZonexPreset.MODERATE,
            createdAtMillis = 0L
        ),
        ZonexSavedScan(
            id = "seed_sweep_75m",
            displayName = "Liquidity Sweep — 75m",
            scannerId = 58,
            timeframe = ZonexTimeframe.M75,
            watchlist = ZonexWatchlist.FNO,
            preset = com.example.domain.zonex.ZonexPreset.MODERATE,
            createdAtMillis = 0L
        )
    )
}
