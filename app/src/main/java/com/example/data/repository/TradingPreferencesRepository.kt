package com.example.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.audio.AudioCueSettings
import com.example.domain.chart.ChartIndicatorPreset
import com.example.domain.model.ChallengeBookConfig
import com.example.domain.model.CustomSquareOffConfig
import com.example.domain.model.FeedSourceType
import com.example.domain.model.PaperBook
import com.example.domain.model.TradingConfig
import com.example.domain.notifications.NotificationPreferences
import com.example.domain.analysis.BreadthFilterConfig
import com.example.domain.analysis.VrpSignalFilterConfig
import com.example.domain.analysis.VwapBandsPreferences
import com.example.domain.caveman.CavePaintingTradeNote
import com.example.domain.caveman.CavemanJournalStore
import com.example.domain.caveman.DailyTribeCheck
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.domain.strategy.AutoPaperTradeConfig
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.WorkbenchState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "paperpulse_prefs")

/** Persistence contract for the user's saved default chart indicator preset. */
interface ChartIndicatorPresetStore {
    val chartIndicatorPresetFlow: Flow<ChartIndicatorPreset>
    suspend fun updateChartIndicatorPreset(preset: ChartIndicatorPreset)
    suspend fun resetChartIndicatorPreset()
}

@Singleton
class TradingPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : ChartIndicatorPresetStore {
    private object Keys {
        val SLIPPAGE_BPS = intPreferencesKey("slippage_bps")
        val FLAT_BROKERAGE = stringPreferencesKey("flat_brokerage")
        val CRYPTO_FEE_PCT = stringPreferencesKey("crypto_fee_pct")
        val FEED_SOURCE = stringPreferencesKey("feed_source")
        val TICK_INTERVAL_MS = longPreferencesKey("tick_interval_ms")
        val BROKER_WS_URL = stringPreferencesKey("broker_ws_url")
        val BROKER_CLIENT_ID = stringPreferencesKey("broker_client_id")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val SIGNAL_NOTIFICATIONS_ENABLED = booleanPreferencesKey("signal_notifications_enabled")
        val USE_FREE_PUBLIC_FEED = booleanPreferencesKey("use_free_public_feed")
        val CHART_ENGINE = stringPreferencesKey("chart_engine")
        val CHART_LIBRARY = stringPreferencesKey("chart_library")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val STRATEGY_WORKBENCH = stringPreferencesKey("strategy_workbench")
        val CHART_INDICATOR_PRESET = stringPreferencesKey("chart_indicator_preset")
        val AUDIO_CUE_SETTINGS = stringPreferencesKey("audio_cue_settings")
        val RSI_SCANNER_FILTER = stringPreferencesKey("rsi_scanner_filter")
        val NOTIFICATION_PREFERENCES = stringPreferencesKey("notification_preferences")
        val RISK_GUARDRAILS = stringPreferencesKey("risk_guardrails")
        val AUTO_PAPER_TRADE = stringPreferencesKey("auto_paper_trade")
        val STRICT_MTF_CONFLUENCE = booleanPreferencesKey("strict_mtf_confluence")
        val ACTIVE_PAPER_BOOK = stringPreferencesKey("active_paper_book")
        val CHALLENGE_BOOK_CONFIG = stringPreferencesKey("challenge_book_config")
        val CUSTOM_SQUARE_OFF = stringPreferencesKey("custom_square_off")
        val AUTO_CLOUD_SYNC = booleanPreferencesKey("auto_cloud_sync")
        val VRP_SIGNAL_FILTER = stringPreferencesKey("vrp_signal_filter")
        val BREADTH_FILTER_CONFIG = stringPreferencesKey("breadth_filter_config")
        val CAVEMAN_GATE_FILTER_ENABLED = booleanPreferencesKey("caveman_gate_filter_enabled")
        val CAVEMAN_JOURNAL_STORE = stringPreferencesKey("caveman_journal_store")
        val PINNED_SIGNALS_TABS = stringSetPreferencesKey("pinned_signals_tabs")
        val VWAP_BANDS_PREFS = stringPreferencesKey("vwap_bands_prefs")
    }

    // Lenient on decode so a blob written by an older build - or a half-written one -
    // degrades to an empty workbench instead of taking the screen down.
    private val workbenchJson = Json { ignoreUnknownKeys = true }

    // Feed token kept strictly in memory only so sensitive credentials are never persisted
    @Volatile
    private var sessionFeedToken: String = ""

    val configFlow: Flow<TradingConfig> = context.dataStore.data.map { prefs ->
        TradingConfig(
            slippageBps = prefs[Keys.SLIPPAGE_BPS] ?: 5,
            flatBrokerage = prefs[Keys.FLAT_BROKERAGE]?.toBigDecimalOrNull() ?: BigDecimal("20.00"),
            cryptoFeePercent = prefs[Keys.CRYPTO_FEE_PCT]?.toBigDecimalOrNull() ?: BigDecimal("0.10"),
            activeFeedSource = prefs[Keys.FEED_SOURCE]?.let {
                runCatching { FeedSourceType.valueOf(it) }.getOrNull()
            } ?: FeedSourceType.SIMULATED,
            tickIntervalMs = prefs[Keys.TICK_INTERVAL_MS] ?: 1000L,
            brokerWsUrl = prefs[Keys.BROKER_WS_URL] ?: "",
            brokerClientId = prefs[Keys.BROKER_CLIENT_ID] ?: "",
            brokerFeedToken = sessionFeedToken,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            signalNotificationsEnabled = prefs[Keys.SIGNAL_NOTIFICATIONS_ENABLED] ?: true,
            useFreePublicMarketFeed = prefs[Keys.USE_FREE_PUBLIC_FEED] ?: true
        )
    }

    val chartEngineFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.CHART_ENGINE] ?: "CANVAS"
    }

    suspend fun updateChartEngine(engineName: String) {
        context.dataStore.edit { it[Keys.CHART_ENGINE] = engineName }
    }

    /**
     * Name of the chart library that draws the web charts (ui.screens.chart.ChartLibrary). Kept as a
     * string so the data layer does not depend on the UI enum; null means "never chosen". Not to
     * be confused with [chartEngineFlow], the Chart screen's Canvas/TradingView toggle.
     */
    val chartLibraryFlow: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.CHART_LIBRARY]
    }

    suspend fun updateChartLibrary(libraryName: String) {
        context.dataStore.edit { it[Keys.CHART_LIBRARY] = libraryName }
    }

    /** Dark is the terminal default; the shell toggle persists the user's choice here. */
    val darkThemeFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.DARK_THEME] ?: true
    }

    suspend fun updateDarkTheme(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    /** Hand-built strategy workbench state: tax lots, rebalance targets, screen rules. */
    val workbenchFlow: Flow<WorkbenchState> = context.dataStore.data.map { prefs ->
        prefs[Keys.STRATEGY_WORKBENCH]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(WorkbenchState.serializer(), raw)
                }.getOrNull()
            }
            ?: WorkbenchState()
    }

    suspend fun updateWorkbench(state: WorkbenchState) {
        val encoded = workbenchJson.encodeToString(WorkbenchState.serializer(), state)
        context.dataStore.edit { it[Keys.STRATEGY_WORKBENCH] = encoded }
    }

    /** Global delta-based POC retest validation toggle shared by Strategy Workbench, Chart, and Signals. */
    val deltaValidationAtPocRetestFlow: Flow<Boolean> = workbenchFlow.map { it.deltaValidationAtPocRetest }

    suspend fun updateDeltaValidationAtPocRetest(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.STRATEGY_WORKBENCH]
                ?.let { raw ->
                    runCatching {
                        workbenchJson.decodeFromString(WorkbenchState.serializer(), raw)
                    }.getOrNull()
                }
                ?: WorkbenchState()
            if (current.deltaValidationAtPocRetest != enabled) {
                val updated = current.copy(deltaValidationAtPocRetest = enabled)
                prefs[Keys.STRATEGY_WORKBENCH] = workbenchJson.encodeToString(WorkbenchState.serializer(), updated)
            }
        }
    }

    /** Saved default indicator preset for Instrument Detail / Chart screens. */
    override val chartIndicatorPresetFlow: Flow<ChartIndicatorPreset> = context.dataStore.data.map { prefs ->
        prefs[Keys.CHART_INDICATOR_PRESET]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(ChartIndicatorPreset.serializer(), raw)
                }.getOrNull()
            }
            ?: ChartIndicatorPreset.DEFAULT
    }

    override suspend fun updateChartIndicatorPreset(preset: ChartIndicatorPreset) {
        val encoded = workbenchJson.encodeToString(ChartIndicatorPreset.serializer(), preset)
        context.dataStore.edit { it[Keys.CHART_INDICATOR_PRESET] = encoded }
    }

    override suspend fun resetChartIndicatorPreset() {
        updateChartIndicatorPreset(ChartIndicatorPreset.DEFAULT)
    }

    /** Persisted Multi-Asset VWAP Bands Pro settings, SD multipliers, alert switches, and presets. */
    val vwapBandsPreferencesFlow: Flow<VwapBandsPreferences> = context.dataStore.data.map { prefs ->
        prefs[Keys.VWAP_BANDS_PREFS]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(VwapBandsPreferences.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: VwapBandsPreferences.DEFAULT
    }

    suspend fun getVwapBandsPreferences(): VwapBandsPreferences = vwapBandsPreferencesFlow.first()

    suspend fun updateVwapBandsPreferences(preferences: VwapBandsPreferences) {
        val encoded = workbenchJson.encodeToString(VwapBandsPreferences.serializer(), preferences.sanitized())
        context.dataStore.edit { it[Keys.VWAP_BANDS_PREFS] = encoded }
    }

    /** Customizable Web Audio API cue settings for order fills and high-probability signals. */
    val audioCueSettingsFlow: Flow<AudioCueSettings> = context.dataStore.data.map { prefs ->
        prefs[Keys.AUDIO_CUE_SETTINGS]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(AudioCueSettings.serializer(), raw)
                }.getOrNull()
            }
            ?: AudioCueSettings.DEFAULT
    }

    suspend fun getAudioCueSettings(): AudioCueSettings = audioCueSettingsFlow.first()

    suspend fun updateAudioCueSettings(settings: AudioCueSettings) {
        val encoded = workbenchJson.encodeToString(AudioCueSettings.serializer(), settings)
        context.dataStore.edit { it[Keys.AUDIO_CUE_SETTINGS] = encoded }
    }

    suspend fun resetAudioCueSettings() {
        updateAudioCueSettings(AudioCueSettings.DEFAULT)
    }

    /** Persistent RSI overbought/oversold filter toggle & band config for the signal scanner. */
    val rsiScannerFilterFlow: Flow<RsiScannerFilterConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.RSI_SCANNER_FILTER]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(RsiScannerFilterConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: RsiScannerFilterConfig.DEFAULT
    }

    suspend fun updateRsiScannerFilter(config: RsiScannerFilterConfig) {
        val encoded = workbenchJson.encodeToString(RsiScannerFilterConfig.serializer(), config.sanitized())
        context.dataStore.edit { it[Keys.RSI_SCANNER_FILTER] = encoded }
    }

    /** Granular notification preferences covering All, Setup, Data Dash, every category, and preference ranges. */
    val notificationPreferencesFlow: Flow<NotificationPreferences> = context.dataStore.data.map { prefs ->
        val stored = prefs[Keys.NOTIFICATION_PREFERENCES]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(NotificationPreferences.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
        if (stored != null) {
            stored
        } else {
            val legacyTrade = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true
            val legacySignal = prefs[Keys.SIGNAL_NOTIFICATIONS_ENABLED] ?: true
            NotificationPreferences.DEFAULT.copy(
                allNotificationsEnabled = legacyTrade || legacySignal,
                tradeActivityEnabled = legacyTrade,
                slTargetExitEnabled = legacyTrade,
                newSignalsEnabled = legacySignal,
                signalOutcomesEnabled = legacySignal,
                setupNotificationsEnabled = legacySignal,
                dataDashNotificationsEnabled = legacySignal
            )
        }
    }

    suspend fun getNotificationPreferences(): NotificationPreferences = notificationPreferencesFlow.first()

    suspend fun updateNotificationPreferences(preferences: NotificationPreferences) {
        val clean = preferences.sanitized()
        val encoded = workbenchJson.encodeToString(NotificationPreferences.serializer(), clean)
        context.dataStore.edit { prefs ->
            prefs[Keys.NOTIFICATION_PREFERENCES] = encoded
            prefs[Keys.NOTIFICATIONS_ENABLED] =
                clean.allNotificationsEnabled && (clean.tradeActivityEnabled || clean.slTargetExitEnabled)
            prefs[Keys.SIGNAL_NOTIFICATIONS_ENABLED] =
                clean.allNotificationsEnabled && (
                    clean.newSignalsEnabled ||
                        clean.signalOutcomesEnabled ||
                        clean.setupNotificationsEnabled ||
                        clean.dataDashNotificationsEnabled ||
                        clean.alertScannerNotificationsEnabled
                    )
        }
    }

    suspend fun resetNotificationPreferences() {
        updateNotificationPreferences(NotificationPreferences.DEFAULT)
    }

    val riskGuardrailConfigFlow: Flow<RiskGuardrailConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.RISK_GUARDRAILS]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(RiskGuardrailConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: RiskGuardrailConfig.DEFAULT
    }

    suspend fun getRiskGuardrailConfig(): RiskGuardrailConfig = riskGuardrailConfigFlow.first()

    suspend fun updateRiskGuardrailConfig(config: RiskGuardrailConfig) {
        val clean = config.sanitized()
        val encoded = workbenchJson.encodeToString(RiskGuardrailConfig.serializer(), clean)
        context.dataStore.edit { it[Keys.RISK_GUARDRAILS] = encoded }
    }

    suspend fun grantRiskGuardrailOverride(durationMinutes: Int = 15, nowMillis: Long = System.currentTimeMillis()) {
        val current = getRiskGuardrailConfig()
        val expiry = nowMillis + durationMinutes.coerceIn(5, 120) * 60_000L
        updateRiskGuardrailConfig(current.copy(overrideUntilMillis = expiry))
    }

    suspend fun clearRiskGuardrailOverride() {
        val current = getRiskGuardrailConfig()
        updateRiskGuardrailConfig(current.copy(overrideUntilMillis = null))
    }

    val autoPaperTradeConfigFlow: Flow<AutoPaperTradeConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.AUTO_PAPER_TRADE]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(AutoPaperTradeConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: AutoPaperTradeConfig.DEFAULT
    }

    suspend fun getAutoPaperTradeConfig(): AutoPaperTradeConfig = autoPaperTradeConfigFlow.first()

    suspend fun updateAutoPaperTradeConfig(config: AutoPaperTradeConfig) {
        val clean = config.sanitized()
        val encoded = workbenchJson.encodeToString(AutoPaperTradeConfig.serializer(), clean)
        context.dataStore.edit { it[Keys.AUTO_PAPER_TRADE] = encoded }
    }

    val strictMtfConfluenceFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.STRICT_MTF_CONFLUENCE] ?: false
    }

    suspend fun updateStrictMtfConfluence(enabled: Boolean) {
        context.dataStore.edit { it[Keys.STRICT_MTF_CONFLUENCE] = enabled }
    }

    val vrpSignalFilterConfigFlow: Flow<VrpSignalFilterConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.VRP_SIGNAL_FILTER]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(VrpSignalFilterConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: VrpSignalFilterConfig.DEFAULT
    }

    suspend fun getVrpSignalFilterConfig(): VrpSignalFilterConfig = vrpSignalFilterConfigFlow.first()

    suspend fun updateVrpSignalFilterConfig(config: VrpSignalFilterConfig) {
        val clean = config.sanitized()
        val encoded = workbenchJson.encodeToString(VrpSignalFilterConfig.serializer(), clean)
        context.dataStore.edit { it[Keys.VRP_SIGNAL_FILTER] = encoded }
    }

    val breadthFilterConfigFlow: Flow<BreadthFilterConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.BREADTH_FILTER_CONFIG]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(BreadthFilterConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: BreadthFilterConfig.DEFAULT
    }

    suspend fun getBreadthFilterConfig(): BreadthFilterConfig = breadthFilterConfigFlow.first()

    suspend fun updateBreadthFilterConfig(config: BreadthFilterConfig) {
        val clean = config.sanitized()
        val encoded = workbenchJson.encodeToString(BreadthFilterConfig.serializer(), clean)
        context.dataStore.edit { it[Keys.BREADTH_FILTER_CONFIG] = encoded }
    }

    val cavemanGateFilterEnabledFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.CAVEMAN_GATE_FILTER_ENABLED] ?: false
    }

    suspend fun updateCavemanGateFilterEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CAVEMAN_GATE_FILTER_ENABLED] = enabled }
    }

    val pinnedSignalsTabsFlow: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[Keys.PINNED_SIGNALS_TABS]?.takeIf { it.isNotEmpty() } ?: DEFAULT_PINNED_SIGNALS_TABS
    }

    suspend fun updatePinnedSignalsTabs(tabKeys: Set<String>) {
        val clean = tabKeys.filter { it.isNotBlank() }.toSet().ifEmpty { DEFAULT_PINNED_SIGNALS_TABS }
        context.dataStore.edit { it[Keys.PINNED_SIGNALS_TABS] = clean }
    }

    val cavemanJournalStoreFlow: Flow<CavemanJournalStore> = context.dataStore.data.map { prefs ->
        prefs[Keys.CAVEMAN_JOURNAL_STORE]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(CavemanJournalStore.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: CavemanJournalStore()
    }

    suspend fun saveDailyTribeCheck(check: DailyTribeCheck) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.CAVEMAN_JOURNAL_STORE]
                ?.let { raw -> runCatching { workbenchJson.decodeFromString(CavemanJournalStore.serializer(), raw) }.getOrNull() }
                ?: CavemanJournalStore()
            val updated = current.copy(
                dailyChecks = current.dailyChecks + (check.dateIst to check)
            ).sanitized()
            prefs[Keys.CAVEMAN_JOURNAL_STORE] = workbenchJson.encodeToString(CavemanJournalStore.serializer(), updated)
        }
    }

    suspend fun saveCavePaintingNote(note: CavePaintingTradeNote) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.CAVEMAN_JOURNAL_STORE]
                ?.let { raw -> runCatching { workbenchJson.decodeFromString(CavemanJournalStore.serializer(), raw) }.getOrNull() }
                ?: CavemanJournalStore()
            val updated = current.copy(
                tradeNotes = current.tradeNotes + (note.tradeId to note)
            ).sanitized()
            prefs[Keys.CAVEMAN_JOURNAL_STORE] = workbenchJson.encodeToString(CavemanJournalStore.serializer(), updated)
        }
    }

    val activePaperBookFlow: Flow<PaperBook> = context.dataStore.data.map { prefs ->
        PaperBook.fromId(prefs[Keys.ACTIVE_PAPER_BOOK])
    }

    suspend fun updateActivePaperBook(book: PaperBook) {
        context.dataStore.edit { it[Keys.ACTIVE_PAPER_BOOK] = book.id }
    }

    val challengeBookConfigFlow: Flow<ChallengeBookConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.CHALLENGE_BOOK_CONFIG]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(ChallengeBookConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: ChallengeBookConfig.DEFAULT
    }

    suspend fun updateChallengeBookConfig(config: ChallengeBookConfig) {
        val clean = config.sanitized()
        val encoded = workbenchJson.encodeToString(ChallengeBookConfig.serializer(), clean)
        context.dataStore.edit { it[Keys.CHALLENGE_BOOK_CONFIG] = encoded }
    }

    val customSquareOffConfigFlow: Flow<CustomSquareOffConfig> = context.dataStore.data.map { prefs ->
        prefs[Keys.CUSTOM_SQUARE_OFF]
            ?.let { raw ->
                runCatching {
                    workbenchJson.decodeFromString(CustomSquareOffConfig.serializer(), raw)
                }.getOrNull()?.sanitized()
            }
            ?: CustomSquareOffConfig.DEFAULT
    }

    suspend fun getCustomSquareOffConfig(): CustomSquareOffConfig = customSquareOffConfigFlow.first()

    suspend fun updateCustomSquareOffConfig(config: CustomSquareOffConfig) {
        val clean = config.sanitized()
        val encoded = workbenchJson.encodeToString(CustomSquareOffConfig.serializer(), clean)
        context.dataStore.edit { it[Keys.CUSTOM_SQUARE_OFF] = encoded }
    }

    val autoCloudSyncEnabledFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.AUTO_CLOUD_SYNC] ?: true
    }

    suspend fun updateAutoCloudSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CLOUD_SYNC] = enabled }
    }

    suspend fun getConfig(): TradingConfig = configFlow.first()

    suspend fun updateSlippageBps(bps: Int) {
        context.dataStore.edit { it[Keys.SLIPPAGE_BPS] = bps.coerceIn(0, 100) }
    }

    suspend fun updateCharges(flatBrokerage: BigDecimal, cryptoFeePct: BigDecimal) {
        context.dataStore.edit {
            it[Keys.FLAT_BROKERAGE] = flatBrokerage.max(BigDecimal.ZERO).toPlainString()
            it[Keys.CRYPTO_FEE_PCT] = cryptoFeePct.max(BigDecimal.ZERO).toPlainString()
        }
    }

    suspend fun updateNotificationsEnabled(enabled: Boolean) {
        val current = getNotificationPreferences()
        updateNotificationPreferences(
            current.copy(
                allNotificationsEnabled = if (enabled) true else current.allNotificationsEnabled,
                tradeActivityEnabled = enabled,
                slTargetExitEnabled = enabled
            )
        )
    }

    suspend fun updateSignalNotificationsEnabled(enabled: Boolean) {
        val current = getNotificationPreferences()
        updateNotificationPreferences(
            current.copy(
                allNotificationsEnabled = if (enabled) true else current.allNotificationsEnabled,
                newSignalsEnabled = enabled,
                signalOutcomesEnabled = enabled,
                setupNotificationsEnabled = enabled,
                dataDashNotificationsEnabled = enabled
            )
        )
    }

    suspend fun updateUseFreePublicMarketFeed(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_FREE_PUBLIC_FEED] = enabled }
    }

    suspend fun updateFeedSettings(
        source: FeedSourceType,
        tickIntervalMs: Long,
        wsUrl: String,
        clientId: String,
        feedToken: String
    ) {
        sessionFeedToken = feedToken
        context.dataStore.edit {
            it[Keys.FEED_SOURCE] = source.name
            it[Keys.TICK_INTERVAL_MS] = tickIntervalMs.coerceIn(300L, 5000L)
            it[Keys.BROKER_WS_URL] = wsUrl
            it[Keys.BROKER_CLIENT_ID] = clientId
        }
    }

    companion object {
        val DEFAULT_PINNED_SIGNALS_TABS: Set<String> = setOf(
            "ACTIVE",
            "MICRO_SL",
            "GAMMA_BLAST",
            "AMD_POC",
            "SETUPS",
            "VWAP_PRO",
            "TV_SUITE",
            "CPR_MOMENTUM",
            "MMC",
            "LION_STOCKS",
            "SWING_SCANNERS",
            "ZONEX",
            "SAVED",
            "HISTORY"
        )
    }
}
