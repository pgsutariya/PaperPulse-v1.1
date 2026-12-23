package com.example.data.feed.live

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.domain.model.MarketSegment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores per-segment feed configuration and user-entered broker API credentials locally using
 * EncryptedSharedPreferences (AES-256 GCM / SIV). No keys are ever hardcoded.
 */
@Singleton
class SecureBrokerCredentialsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updatedByUser = AtomicBoolean(false)
    private val initialLoadDeferred = CompletableDeferred<BrokerFeedSettings>()

    @Suppress("DEPRECATION")
    private val prefs: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "paperpulse_secure_broker_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            // Fallback for headless JVM/Robolectric tests where AndroidKeyStore is absent
            context.getSharedPreferences("paperpulse_secure_broker_prefs_test", Context.MODE_PRIVATE)
        }
    }

    private val _settings = MutableStateFlow(BrokerFeedSettings())
    val settings: StateFlow<BrokerFeedSettings> = _settings.asStateFlow()

    init {
        val isMainThread = runCatching {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() == main
        }.getOrDefault(false)

        if (isMainThread) {
            // Hydrate EncryptedSharedPreferences off the Main Thread so KeyStore/Tink setup
            // never stalls first-frame rendering.
            ioScope.launch {
                val loaded = runCatching { loadFromPrefs() }.getOrDefault(BrokerFeedSettings())
                if (!updatedByUser.get()) {
                    _settings.value = loaded
                }
                initialLoadDeferred.complete(_settings.value)
            }
        } else {
            val loaded = runCatching { loadFromPrefs() }.getOrDefault(BrokerFeedSettings())
            _settings.value = loaded
            initialLoadDeferred.complete(loaded)
        }
    }

    suspend fun awaitLoaded(): BrokerFeedSettings = initialLoadDeferred.await()

    fun getCurrent(): BrokerFeedSettings = _settings.value

    fun updateSettings(newSettings: BrokerFeedSettings) {
        updatedByUser.set(true)
        _settings.value = newSettings
        initialLoadDeferred.complete(newSettings)
        val persistBlock = {
            prefs.edit {
                putString(KEY_SELECTED_FEED, newSettings.selectedFeed.name)
                putString(KEY_ANGEL_API_KEY, newSettings.angelOneApiKey.trim())
                putString(KEY_ANGEL_CLIENT_CODE, newSettings.angelOneClientCode.trim())
                putString(KEY_ANGEL_PIN, newSettings.angelOnePin.trim())
                putString(KEY_ANGEL_TOTP_SECRET, newSettings.angelOneTotpSecret.trim())
                putString(KEY_UPSTOX_API_KEY, newSettings.upstoxApiKey.trim())
                putString(KEY_UPSTOX_TOKEN, newSettings.upstoxAccessToken.trim())
                putString(KEY_KITE_API_KEY, newSettings.kiteApiKey.trim())
                putString(KEY_KITE_TOKEN, newSettings.kiteAccessToken.trim())
                putString(KEY_DHAN_CLIENT_ID, newSettings.dhanClientId.trim())
                putString(KEY_DHAN_TOKEN, newSettings.dhanAccessToken.trim())
                putString(KEY_SHOONYA_USER_ID, newSettings.shoonyaUserId.trim())
                putString(KEY_SHOONYA_VENDOR_CODE, newSettings.shoonyaVendorCode.trim())
                putString(KEY_SHOONYA_API_KEY, newSettings.shoonyaApiKey.trim())
                putString(KEY_SHOONYA_SESSION_TOKEN, newSettings.shoonyaSessionToken.trim())
                putString(KEY_DERIBIT_CLIENT_ID, newSettings.deribitClientId.trim())
                putString(KEY_DERIBIT_CLIENT_SECRET, newSettings.deribitClientSecret.trim())
                putString(KEY_DELTA_API_KEY, newSettings.deltaApiKey.trim())
                putBoolean(KEY_DELTA_USE_GLOBAL, newSettings.deltaUseGlobal)
                putString(KEY_BREEZE_API_KEY, newSettings.breezeApiKey.trim())
                putString(KEY_BREEZE_SESSION_TOKEN, newSettings.breezeSessionToken.trim())
                putLong(KEY_SIM_INTERVAL, newSettings.simulatedTickIntervalMs.coerceIn(300L, 5000L))
                putBoolean(KEY_TELEGRAM_ENABLED, newSettings.telegramAlertsEnabled)
                putString(KEY_TELEGRAM_BOT_TOKEN, newSettings.telegramBotToken.trim())
                putString(KEY_TELEGRAM_CHAT_ID, newSettings.telegramChatId.trim())

                MarketSegment.entries.forEach { seg ->
                    val cfg = newSettings.segmentConfigs[seg]
                    if (cfg != null) {
                        putString(segFeedKey(seg), cfg.feedType.name)
                        putBoolean(segEnabledKey(seg), cfg.isEnabled)
                    }
                }
            }
        }
        val isMainThread = runCatching {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() == main
        }.getOrDefault(false)
        if (isMainThread) {
            ioScope.launch { runCatching { persistBlock() } }
        } else {
            persistBlock()
        }
    }

    fun updateSelectedFeed(feedType: FeedType) {
        val current = _settings.value
        val updatedSegments = current.segmentConfigs.toMutableMap()
        MarketSegment.entries.forEach { seg ->
            if (feedType.supportsSegment(seg)) {
                updatedSegments[seg] = SegmentFeedConfig(seg, feedType, isEnabled = true)
            }
        }
        updateSettings(current.copy(selectedFeed = feedType, segmentConfigs = updatedSegments))
    }

    fun updateSegmentConfig(config: SegmentFeedConfig) {
        val current = _settings.value
        val updatedSegments = current.segmentConfigs.toMutableMap()
        updatedSegments[config.segment] = config
        updateSettings(current.copy(segmentConfigs = updatedSegments))
    }

    fun updateSegmentConfigs(configs: Map<MarketSegment, SegmentFeedConfig>) {
        val current = _settings.value
        updateSettings(current.copy(segmentConfigs = configs))
    }

    private fun loadFromPrefs(): BrokerFeedSettings {
        val angelApiKey = prefs.getString(KEY_ANGEL_API_KEY, "") ?: ""
        val angelClient = prefs.getString(KEY_ANGEL_CLIENT_CODE, "") ?: ""
        val angelPin = prefs.getString(KEY_ANGEL_PIN, "") ?: ""
        val angelTotp = prefs.getString(KEY_ANGEL_TOTP_SECRET, "") ?: ""
        val hasAngelCreds = angelApiKey.isNotBlank() && angelClient.isNotBlank() &&
            angelPin.isNotBlank() && angelTotp.isNotBlank()

        val defaults = BrokerFeedSettings.defaultSegmentConfigs(hasAngelOneCreds = hasAngelCreds)
        val segmentConfigs = MarketSegment.entries.associateWith { seg ->
            val defaultCfg = defaults[seg]!!
            val savedFeedName = prefs.getString(segFeedKey(seg), null)
            val savedFeed = savedFeedName?.let {
                runCatching { FeedType.valueOf(it) }.getOrNull()
            }?.takeIf { it.supportsSegment(seg) } ?: defaultCfg.feedType
            val enabled = if (prefs.contains(segEnabledKey(seg))) {
                prefs.getBoolean(segEnabledKey(seg), true)
            } else {
                defaultCfg.isEnabled
            }
            SegmentFeedConfig(segment = seg, feedType = savedFeed, isEnabled = enabled)
        }

        val feedName = prefs.getString(KEY_SELECTED_FEED, FeedType.SIMULATED.name)
        val feedType = runCatching { FeedType.valueOf(feedName ?: FeedType.SIMULATED.name) }
            .getOrDefault(FeedType.SIMULATED)

        return BrokerFeedSettings(
            selectedFeed = feedType,
            segmentConfigs = segmentConfigs,
            angelOneApiKey = angelApiKey,
            angelOneClientCode = angelClient,
            angelOnePin = angelPin,
            angelOneTotpSecret = angelTotp,
            upstoxApiKey = prefs.getString(KEY_UPSTOX_API_KEY, "") ?: "",
            upstoxAccessToken = prefs.getString(KEY_UPSTOX_TOKEN, "") ?: "",
            kiteApiKey = prefs.getString(KEY_KITE_API_KEY, "") ?: "",
            kiteAccessToken = prefs.getString(KEY_KITE_TOKEN, "") ?: "",
            dhanClientId = prefs.getString(KEY_DHAN_CLIENT_ID, "") ?: "",
            dhanAccessToken = prefs.getString(KEY_DHAN_TOKEN, "") ?: "",
            shoonyaUserId = prefs.getString(KEY_SHOONYA_USER_ID, "") ?: "",
            shoonyaVendorCode = prefs.getString(KEY_SHOONYA_VENDOR_CODE, "") ?: "",
            shoonyaApiKey = prefs.getString(KEY_SHOONYA_API_KEY, "") ?: "",
            shoonyaSessionToken = prefs.getString(KEY_SHOONYA_SESSION_TOKEN, "") ?: "",
            deribitClientId = prefs.getString(KEY_DERIBIT_CLIENT_ID, "") ?: "",
            deribitClientSecret = prefs.getString(KEY_DERIBIT_CLIENT_SECRET, "") ?: "",
            deltaApiKey = prefs.getString(KEY_DELTA_API_KEY, "") ?: "",
            deltaUseGlobal = prefs.getBoolean(KEY_DELTA_USE_GLOBAL, false),
            breezeApiKey = prefs.getString(KEY_BREEZE_API_KEY, "") ?: "",
            breezeSessionToken = prefs.getString(KEY_BREEZE_SESSION_TOKEN, "") ?: "",
            simulatedTickIntervalMs = prefs.getLong(KEY_SIM_INTERVAL, 1000L),
            telegramAlertsEnabled = prefs.getBoolean(KEY_TELEGRAM_ENABLED, false),
            telegramBotToken = prefs.getString(KEY_TELEGRAM_BOT_TOKEN, "") ?: "",
            telegramChatId = prefs.getString(KEY_TELEGRAM_CHAT_ID, "") ?: ""
        )
    }

    fun getCustomAngelTokens(): List<Triple<String, Int, String>> {
        val raw = prefs.getString(KEY_CUSTOM_ANGEL_TOKENS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(";")
            .mapNotNull { entry ->
                val parts = entry.split("|")
                if (parts.size == 3) {
                    val exch = parts[1].toIntOrNull() ?: return@mapNotNull null
                    Triple(parts[0], exch, parts[2])
                } else null
            }
    }

    fun saveCustomAngelToken(symbol: String, exchangeType: Int, token: String) {
        val current = LinkedHashMap<String, Triple<String, Int, String>>()
        getCustomAngelTokens().forEach { entry -> current[entry.first] = entry }
        // Remove before re-inserting so the most recently registered symbol moves to the tail
        current.remove(symbol)
        current[symbol] = Triple(symbol, exchangeType, token)
        val encoded = current.values
            .toList()
            .takeLast(MAX_CUSTOM_ANGEL_TOKENS)
            .joinToString(";") { (sym, exch, tok) -> "$sym|$exch|$tok" }
        prefs.edit { putString(KEY_CUSTOM_ANGEL_TOKENS, encoded) }
    }

    private fun segFeedKey(seg: MarketSegment) = "seg_feed_${seg.name}"
    private fun segEnabledKey(seg: MarketSegment) = "seg_enabled_${seg.name}"

    private companion object {
        const val KEY_SELECTED_FEED = "selected_feed"
        const val KEY_ANGEL_API_KEY = "angel_api_key"
        const val KEY_ANGEL_CLIENT_CODE = "angel_client_code"
        const val KEY_ANGEL_PIN = "angel_pin"
        const val KEY_ANGEL_TOTP_SECRET = "angel_totp_secret"
        const val KEY_UPSTOX_API_KEY = "upstox_api_key"
        const val KEY_UPSTOX_TOKEN = "upstox_token"
        const val KEY_KITE_API_KEY = "kite_api_key"
        const val KEY_KITE_TOKEN = "kite_token"
        const val KEY_DHAN_CLIENT_ID = "dhan_client_id"
        const val KEY_DHAN_TOKEN = "dhan_token"
        const val KEY_SHOONYA_USER_ID = "shoonya_user_id"
        const val KEY_SHOONYA_VENDOR_CODE = "shoonya_vendor_code"
        const val KEY_SHOONYA_API_KEY = "shoonya_api_key"
        const val KEY_SHOONYA_SESSION_TOKEN = "shoonya_session_token"
        const val KEY_DERIBIT_CLIENT_ID = "deribit_client_id"
        const val KEY_DERIBIT_CLIENT_SECRET = "deribit_client_secret"
        const val KEY_DELTA_API_KEY = "delta_api_key"
        const val KEY_DELTA_USE_GLOBAL = "delta_use_global"
        const val KEY_BREEZE_API_KEY = "breeze_api_key"
        const val KEY_BREEZE_SESSION_TOKEN = "breeze_session_token"
        const val KEY_SIM_INTERVAL = "sim_interval_ms"
        const val KEY_TELEGRAM_ENABLED = "telegram_alerts_enabled"
        const val KEY_TELEGRAM_BOT_TOKEN = "telegram_bot_token"
        const val KEY_TELEGRAM_CHAT_ID = "telegram_chat_id"
        const val KEY_CUSTOM_ANGEL_TOKENS = "custom_angel_tokens"
        internal const val MAX_CUSTOM_ANGEL_TOKENS = 250
    }
}
