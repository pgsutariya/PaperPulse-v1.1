package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.strategy.GammaBlastEngine
import com.example.domain.strategy.GammaBlastTrade
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.gammaBlastDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "gamma_blast_book"
)

data class GammaBlastBookSnapshot(
    val trades: List<GammaBlastTrade> = emptyList(),
    val alertsEnabled: Boolean = true,
    val autoSyncEnabled: Boolean = true,
    val allow1DteMode: Boolean = false,
    val riskBudgetInr: Double = 5_000.0,
    val riskBudgetEnabled: Boolean = true,
    val dailyLimitsEnabled: Boolean = false,
    val maxTradesPerSymDay: Int = GammaBlastEngine.MAX_TRADES_PER_SYM_DAY,
    val maxLossesPerSymDay: Int = GammaBlastEngine.MAX_LOSSES_PER_SYM_DAY
)

/**
 * Durable DataStore persistence for the standalone Gamma Blast paper-trading book.
 * Isolated from Micro SL, Signal Tracker, BTST, and Positions.
 */
@Singleton
class GammaBlastBookStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val keyTrades = stringPreferencesKey("gamma_blast_trades_json")
    private val keyAlerts = booleanPreferencesKey("gamma_blast_alerts_enabled")
    private val keyAutoSync = booleanPreferencesKey("gamma_blast_auto_sync_enabled")
    private val keyAllow1Dte = booleanPreferencesKey("gamma_blast_allow_1dte")
    private val keyRiskBudget = doublePreferencesKey("gamma_blast_risk_budget_inr")
    private val keyRiskBudgetEnabled = booleanPreferencesKey("gamma_blast_risk_budget_enabled")
    private val keyDailyLimitsEnabled = booleanPreferencesKey("gamma_blast_daily_limits_enabled")
    private val keyMaxTradesPerDay = intPreferencesKey("gamma_blast_max_trades_per_day")
    private val keyMaxLossesPerDay = intPreferencesKey("gamma_blast_max_losses_per_day")

    val bookFlow: Flow<GammaBlastBookSnapshot> = context.gammaBlastDataStore.data.map { prefs ->
        val trades = prefs[keyTrades]?.let { raw ->
            runCatching { json.decodeFromString<List<GammaBlastTrade>>(raw) }.getOrNull()
        } ?: emptyList()
        GammaBlastBookSnapshot(
            trades = trades,
            alertsEnabled = prefs[keyAlerts] ?: true,
            autoSyncEnabled = prefs[keyAutoSync] ?: true,
            allow1DteMode = prefs[keyAllow1Dte] ?: false,
            riskBudgetInr = (prefs[keyRiskBudget] ?: 5_000.0).coerceIn(500.0, 10_000_000.0),
            riskBudgetEnabled = prefs[keyRiskBudgetEnabled] ?: true,
            dailyLimitsEnabled = prefs[keyDailyLimitsEnabled] ?: false,
            maxTradesPerSymDay = (prefs[keyMaxTradesPerDay] ?: GammaBlastEngine.MAX_TRADES_PER_SYM_DAY).coerceIn(1, 100),
            maxLossesPerSymDay = (prefs[keyMaxLossesPerDay] ?: GammaBlastEngine.MAX_LOSSES_PER_SYM_DAY).coerceIn(1, 50)
        )
    }

    suspend fun saveTrades(trades: List<GammaBlastTrade>) {
        context.gammaBlastDataStore.edit { it[keyTrades] = json.encodeToString(trades) }
    }

    suspend fun setAlertsEnabled(enabled: Boolean) {
        context.gammaBlastDataStore.edit { it[keyAlerts] = enabled }
    }

    suspend fun setAutoSyncEnabled(enabled: Boolean) {
        context.gammaBlastDataStore.edit { it[keyAutoSync] = enabled }
    }

    suspend fun setAllow1DteMode(enabled: Boolean) {
        context.gammaBlastDataStore.edit { it[keyAllow1Dte] = enabled }
    }

    suspend fun setRiskBudgetInr(budget: Double) {
        context.gammaBlastDataStore.edit { it[keyRiskBudget] = budget.coerceIn(500.0, 10_000_000.0) }
    }

    suspend fun setRiskBudgetEnabled(enabled: Boolean) {
        context.gammaBlastDataStore.edit { it[keyRiskBudgetEnabled] = enabled }
    }

    suspend fun setDailyLimitsEnabled(enabled: Boolean) {
        context.gammaBlastDataStore.edit { it[keyDailyLimitsEnabled] = enabled }
    }

    suspend fun setDailyLimits(maxTrades: Int, maxLosses: Int) {
        context.gammaBlastDataStore.edit {
            it[keyMaxTradesPerDay] = maxTrades.coerceIn(1, 100)
            it[keyMaxLossesPerDay] = maxLosses.coerceIn(1, 50)
        }
    }

    suspend fun clearAll() {
        context.gammaBlastDataStore.edit { it.remove(keyTrades) }
    }
}
