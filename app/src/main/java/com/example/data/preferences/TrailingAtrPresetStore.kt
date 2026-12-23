package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.trailingAtrDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "trailing_atr_presets"
)

@Serializable
data class TrailingAtrPreset(
    val profileName: String = "BALANCED_INTRADAY",
    val timeframeName: String = "M5",
    val atrPeriod: Int = 14,
    val slMult: String = "1.5",
    val tslStepMult: String = "0.50",
    val targetMult: String = "2.5",
    val targetStepMult: String = "0.75",
    val activationAtr: String = "1.0",
    val autoAdaptVol: Boolean = true,
    val autoTargetSteps: Boolean = true,
    val targetStepModeName: String = "ATR_STEP",
    val ladderSteps: Int = 4,
    val customTslStepDist: String = "",
    val customTargetStepDist: String = "",
    val stepMultiplier: String = "1.00",
    val rStepIncrement: String = "0.50"
)

data class TrailingAtrPresetBundle(
    val globalDefault: TrailingAtrPreset? = null,
    val symbolPresets: Map<String, TrailingAtrPreset> = emptyMap()
) {
    fun resolveFor(symbol: String): Pair<TrailingAtrPreset?, String> {
        val clean = symbol.trim().uppercase()
        symbolPresets[clean]?.let { return it to "Symbol Preset" }
        globalDefault?.let { return it to "Global Default" }
        return null to "Built-in"
    }
}

/**
 * Durable DataStore persistence for Trailing ATR Workbench presets.
 * Supports both a shared Global Default preset and per-symbol overrides.
 */
@Singleton
class TrailingAtrPresetStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val keyGlobal = stringPreferencesKey("global_default_preset_json")
    private val keySymbols = stringPreferencesKey("symbol_presets_map_json")

    val presetsFlow: Flow<TrailingAtrPresetBundle> = context.trailingAtrDataStore.data.map { prefs ->
        val global = prefs[keyGlobal]?.let { raw ->
            runCatching { json.decodeFromString<TrailingAtrPreset>(raw) }.getOrNull()
        }
        val bySymbol = prefs[keySymbols]?.let { raw ->
            runCatching { json.decodeFromString<Map<String, TrailingAtrPreset>>(raw) }.getOrNull()
        } ?: emptyMap()
        TrailingAtrPresetBundle(globalDefault = global, symbolPresets = bySymbol)
    }

    suspend fun saveGlobalDefault(preset: TrailingAtrPreset) {
        context.trailingAtrDataStore.edit { prefs ->
            prefs[keyGlobal] = json.encodeToString(preset)
        }
    }

    suspend fun saveSymbolPreset(symbol: String, preset: TrailingAtrPreset) {
        val clean = symbol.trim().uppercase()
        if (clean.isEmpty()) return
        context.trailingAtrDataStore.edit { prefs ->
            val current = prefs[keySymbols]?.let { raw ->
                runCatching { json.decodeFromString<Map<String, TrailingAtrPreset>>(raw) }.getOrNull()
            } ?: emptyMap()
            prefs[keySymbols] = json.encodeToString(current + (clean to preset))
        }
    }

    suspend fun deleteSymbolPreset(symbol: String) {
        val clean = symbol.trim().uppercase()
        if (clean.isEmpty()) return
        context.trailingAtrDataStore.edit { prefs ->
            val current = prefs[keySymbols]?.let { raw ->
                runCatching { json.decodeFromString<Map<String, TrailingAtrPreset>>(raw) }.getOrNull()
            } ?: emptyMap()
            prefs[keySymbols] = json.encodeToString(current - clean)
        }
    }
}
