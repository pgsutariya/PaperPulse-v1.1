package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.strategy.MicroSlTrade
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.microSlDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "micro_sl_book"
)

data class MicroSlBookSnapshot(
    val trades: List<MicroSlTrade> = emptyList(),
    val alertsEnabled: Boolean = true,
    val autoSyncEnabled: Boolean = true
)

/**
 * Durable DataStore persistence for the standalone Dynamic Micro SL paper-trading book.
 * Equivalent to micro_book.json — completely isolated from Signal Tracker, BTST, and Positions.
 */
@Singleton
class MicroSlBookStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val keyTrades = stringPreferencesKey("micro_sl_trades_json")
    private val keyAlerts = booleanPreferencesKey("micro_sl_alerts_enabled")
    private val keyAutoSync = booleanPreferencesKey("micro_sl_auto_sync_enabled")

    val bookFlow: Flow<MicroSlBookSnapshot> = context.microSlDataStore.data.map { prefs ->
        val trades = prefs[keyTrades]?.let { raw ->
            runCatching { json.decodeFromString<List<MicroSlTrade>>(raw) }.getOrNull()
        } ?: emptyList()
        val alerts = prefs[keyAlerts] ?: true
        val autoSync = prefs[keyAutoSync] ?: true
        MicroSlBookSnapshot(trades = trades, alertsEnabled = alerts, autoSyncEnabled = autoSync)
    }

    suspend fun saveTrades(trades: List<MicroSlTrade>) {
        context.microSlDataStore.edit { prefs ->
            prefs[keyTrades] = json.encodeToString(trades)
        }
    }

    suspend fun setAlertsEnabled(enabled: Boolean) {
        context.microSlDataStore.edit { prefs ->
            prefs[keyAlerts] = enabled
        }
    }

    suspend fun setAutoSyncEnabled(enabled: Boolean) {
        context.microSlDataStore.edit { prefs ->
            prefs[keyAutoSync] = enabled
        }
    }

    suspend fun clearAll() {
        context.microSlDataStore.edit { prefs ->
            prefs.remove(keyTrades)
        }
    }
}
