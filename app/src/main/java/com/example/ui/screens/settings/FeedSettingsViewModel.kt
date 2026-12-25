package com.example.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiConnectionState
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.ai.AiProvider
import com.example.data.ai.AiProviderConfig
import com.example.data.ai.SecureAiConfigStore
import com.example.data.feed.live.AngelOnePriceFeed
import com.example.data.feed.live.BrokerFeedSettings
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SegmentFeedConfig
import com.example.data.feed.live.SegmentFeedStatus
import android.content.Context
import com.example.data.cloud.CloudBackupRepository
import com.example.data.cloud.CloudSyncSummary
import com.example.data.cloud.GoogleAuthManager
import com.example.data.cloud.StrategySyncProfileDoc
import com.example.data.notifications.TelegramAlertClient
import com.example.data.notifications.TelegramAlertConfig
import com.example.data.notifications.WebAudioCueEngine
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.audio.AudioCueEvent
import com.example.domain.audio.AudioCueSettings
import com.example.domain.engine.RiskMath
import com.example.domain.model.AccountState
import com.example.domain.model.CapitalTransaction
import com.example.domain.model.ChallengeBookConfig
import com.example.domain.model.CustomSquareOffConfig
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.TradingConfig
import com.example.domain.notifications.NotificationPreferences
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.ui.screens.chart.ChartLibrary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.net.URLEncoder
import javax.inject.Inject

data class FeedSettingsUiState(
    val config: TradingConfig = TradingConfig(),
    val brokerSettings: BrokerFeedSettings = BrokerFeedSettings(),
    val aiConfig: AiProviderConfig = AiProviderConfig(),
    val aiConnectionStatus: AiConnectionStatus = AiConnectionStatus(),
    val segmentConfigs: Map<MarketSegment, SegmentFeedConfig> = emptyMap(),
    val feedStatuses: Map<FeedType, LiveConnectionStatus> = emptyMap(),
    val liveConnectionStatus: LiveConnectionStatus = LiveConnectionStatus.DISCONNECTED,
    val liveStatusMessage: String = "",
    val segmentStatuses: Map<MarketSegment, SegmentFeedStatus> = emptyMap(),
    val riskControlsSuspended: Boolean = false,
    val suspendedBannerMessage: String = "",
    val instruments: List<Instrument> = emptyList(),
    val accountState: AccountState = AccountState(BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal.ZERO),
    val capitalTransactions: List<CapitalTransaction> = emptyList(),
    val angelDiagnosticLoading: Boolean = false,
    val angelDiagnosticResult: String? = null,
    val audioCueSettings: AudioCueSettings = AudioCueSettings.DEFAULT,
    val audioEngineStatus: String = "Web Audio API Ready",
    val notificationPreferences: NotificationPreferences = NotificationPreferences.DEFAULT,
    val riskGuardrailConfig: RiskGuardrailConfig = RiskGuardrailConfig.DEFAULT,
    val indiaGuardrailStatus: RiskGuardrailStatus = RiskGuardrailStatus(),
    val cryptoGuardrailStatus: RiskGuardrailStatus = RiskGuardrailStatus(),
    val cloudSyncSummary: CloudSyncSummary = CloudSyncSummary(),
    val cloudAuthBusy: Boolean = false,
    val customSquareOffConfig: CustomSquareOffConfig = CustomSquareOffConfig.DEFAULT,
    val challengeBookConfig: ChallengeBookConfig = ChallengeBookConfig.DEFAULT
)

@HiltViewModel
class FeedSettingsViewModel @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val tradingRepository: TradingRepository,
    private val angelOnePriceFeed: AngelOnePriceFeed,
    private val aiConfigStore: SecureAiConfigStore,
    private val aiMarketRepository: AiMarketRepository,
    private val webAudioCueEngine: WebAudioCueEngine,
    private val googleAuthManager: GoogleAuthManager,
    private val cloudBackupRepository: CloudBackupRepository,
    private val telegramAlertClient: TelegramAlertClient
) : ViewModel() {

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _angelDiagnosticState = MutableStateFlow<Pair<Boolean, String?>>(false to null)
    private val _cloudAuthBusy = MutableStateFlow(false)
    private val _cloudAuthError = MutableStateFlow<String?>(null)
    private var autoConnectJob: Job? = null

    init {
        val currentAi = aiConfigStore.getCurrent()
        if (currentAi.autoConnect &&
            aiMarketRepository.connectionStatus.value.state == AiConnectionState.IDLE &&
            (!currentAi.provider.requiresApiKey || currentAi.apiKey.isNotBlank())
        ) {
            viewModelScope.launch {
                aiMarketRepository.autoConnectAndFetchModels(currentAi, isBackgroundAutoConnect = true)
            }
        }
    }

    private val liveFeedStateFlow = combine(
        marketDataRepository.brokerSettings,
        marketDataRepository.segmentConfigs,
        marketDataRepository.observeFeedStatus(),
        marketDataRepository.liveConnectionStatus,
        marketDataRepository.liveStatusMessage
    ) { settings, segConfigs, feedMap, connStatus, statusMsg ->
        LiveFeedSnapshot(settings, segConfigs, feedMap, connStatus, statusMsg)
    }

    private val safetyStateFlow = combine(
        marketDataRepository.segmentStatuses,
        marketDataRepository.riskControlsSuspended,
        marketDataRepository.suspendedBannerMessage,
        tradingRepository.accountState,
        tradingRepository.capitalTransactions
    ) { segStatuses, suspended, bannerMsg, account, capTxns ->
        SafetyAndCapitalSnapshot(segStatuses, suspended, bannerMsg, account, capTxns)
    }

    private val configAndAiFlow = combine(
        prefsRepository.configFlow,
        aiConfigStore.config,
        aiMarketRepository.connectionStatus,
        prefsRepository.audioCueSettingsFlow,
        webAudioCueEngine.engineStatus,
        prefsRepository.notificationPreferencesFlow
    ) { values ->
        ConfigAndAudioSnapshot(
            config = values[0] as TradingConfig,
            aiConfig = values[1] as AiProviderConfig,
            aiStatus = values[2] as AiConnectionStatus,
            audioSettings = values[3] as AudioCueSettings,
            audioStatus = values[4] as String,
            notificationPreferences = values[5] as NotificationPreferences
        )
    }

    private val guardrailAndDiagFlow = combine(
        _angelDiagnosticState,
        prefsRepository.riskGuardrailConfigFlow,
        tradingRepository.observeRiskGuardrailStatus(isUsdBook = false),
        tradingRepository.observeRiskGuardrailStatus(isUsdBook = true),
        prefsRepository.customSquareOffConfigFlow,
        prefsRepository.challengeBookConfigFlow
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val diag = arr[0] as Pair<Boolean, String?>
        GuardrailAndDiagSnapshot(
            angelDiagnosticLoading = diag.first,
            angelDiagnosticResult = diag.second,
            riskGuardrailConfig = arr[1] as RiskGuardrailConfig,
            indiaGuardrailStatus = arr[2] as RiskGuardrailStatus,
            cryptoGuardrailStatus = arr[3] as RiskGuardrailStatus,
            customSquareOff = arr[4] as CustomSquareOffConfig,
            challengeBook = arr[5] as ChallengeBookConfig
        )
    }

    private val cloudStateFlow = combine(
        cloudBackupRepository.syncSummary,
        _cloudAuthBusy,
        _cloudAuthError
    ) { summary, busy, authErr ->
        val mergedSummary = if (authErr != null && summary.errorMessage.isNullOrBlank()) {
            summary.copy(errorMessage = authErr)
        } else {
            summary
        }
        mergedSummary to busy
    }

    val uiState: StateFlow<FeedSettingsUiState> = combine(
        configAndAiFlow,
        liveFeedStateFlow,
        safetyStateFlow,
        marketDataRepository.instruments,
        guardrailAndDiagFlow,
        cloudStateFlow
    ) { values ->
        val cfgAudio = values[0] as ConfigAndAudioSnapshot
        val live = values[1] as LiveFeedSnapshot
        val safety = values[2] as SafetyAndCapitalSnapshot
        @Suppress("UNCHECKED_CAST")
        val instruments = values[3] as List<Instrument>
        val guardDiag = values[4] as GuardrailAndDiagSnapshot
        @Suppress("UNCHECKED_CAST")
        val cloudPair = values[5] as Pair<CloudSyncSummary, Boolean>
        FeedSettingsUiState(
            config = cfgAudio.config,
            brokerSettings = live.settings,
            aiConfig = cfgAudio.aiConfig,
            aiConnectionStatus = cfgAudio.aiStatus,
            segmentConfigs = live.segConfigs,
            feedStatuses = live.feedMap,
            liveConnectionStatus = live.connStatus,
            liveStatusMessage = live.statusMsg,
            segmentStatuses = safety.statuses,
            riskControlsSuspended = safety.suspended,
            suspendedBannerMessage = safety.bannerMsg,
            instruments = instruments,
            accountState = safety.account,
            capitalTransactions = safety.capitalTransactions,
            angelDiagnosticLoading = guardDiag.angelDiagnosticLoading,
            angelDiagnosticResult = guardDiag.angelDiagnosticResult,
            audioCueSettings = cfgAudio.audioSettings,
            audioEngineStatus = cfgAudio.audioStatus,
            notificationPreferences = cfgAudio.notificationPreferences,
            riskGuardrailConfig = guardDiag.riskGuardrailConfig,
            indiaGuardrailStatus = guardDiag.indiaGuardrailStatus,
            cryptoGuardrailStatus = guardDiag.cryptoGuardrailStatus,
            cloudSyncSummary = cloudPair.first,
            cloudAuthBusy = cloudPair.second,
            customSquareOffConfig = guardDiag.customSquareOff,
            challengeBookConfig = guardDiag.challengeBook
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = FeedSettingsUiState()
    )

    fun signInWithGoogle(context: Context) {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch {
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            cloudBackupRepository.clearFeedback()
            val result = googleAuthManager.signInInteractive(context)
            _cloudAuthBusy.value = false
            result.onSuccess { user ->
                _messages.emit("Signed in as ${user.displayName}")
            }.onFailure { err ->
                val msg = err.message ?: "Google Sign-In failed."
                _cloudAuthError.value = msg
                _messages.emit(msg)
            }
        }
    }

    fun switchGoogleAccount(context: Context) {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch {
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            cloudBackupRepository.clearFeedback()
            val result = googleAuthManager.switchAccount(context)
            _cloudAuthBusy.value = false
            result.onSuccess { user ->
                _messages.emit("Switched Google account to ${user.email.ifBlank { user.displayName }}")
            }.onFailure { err ->
                val msg = err.message ?: "Account switch cancelled."
                _cloudAuthError.value = msg
                _messages.emit(msg)
            }
        }
    }

    fun signOutGoogle() {
        viewModelScope.launch {
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            cloudBackupRepository.clearFeedback()
            googleAuthManager.signOut()
            _cloudAuthBusy.value = false
            _messages.emit("Signed out of Google Cloud Sync")
        }
    }

    fun backupCloudData(profileName: String) {
        viewModelScope.launch {
            val res = cloudBackupRepository.backupAllLocalData(profileName)
            res.onSuccess { count ->
                _messages.emit("Cloud backup synced ($count trades)")
            }.onFailure { err ->
                _messages.emit(err.message ?: "Cloud backup failed")
            }
        }
    }

    fun restoreCloudData() {
        viewModelScope.launch {
            val res = cloudBackupRepository.restoreFromCloud()
            res.onSuccess { restored ->
                _messages.emit("Restored ${restored.restoredJournalEntries} trades from Cloud")
            }.onFailure { err ->
                _messages.emit(err.message ?: "Cloud restore failed")
            }
        }
    }

    fun activateCloudProfile(profile: StrategySyncProfileDoc) {
        viewModelScope.launch {
            val res = cloudBackupRepository.activateCloudProfile(profile)
            res.onSuccess {
                _messages.emit("Activated profile \"${profile.profileName}\"")
            }.onFailure { err ->
                _messages.emit(err.message ?: "Profile switch failed")
            }
        }
    }

    fun setAutoCloudSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            cloudBackupRepository.setAutoSyncEnabled(enabled)
            _messages.emit(if (enabled) "Real-time cloud sync enabled" else "Real-time cloud sync paused")
        }
    }

    fun loadSavedDraftForAgent(provider: AiProvider): AiProviderConfig {
        val current = aiConfigStore.getCurrent()
        return AiProviderConfig(
            provider = provider,
            apiKey = aiConfigStore.getSavedKeyFor(provider),
            modelName = aiConfigStore.getSavedModelFor(provider),
            customBaseUrl = aiConfigStore.getSavedBaseUrlFor(provider),
            autoConnect = current.autoConnect
        )
    }

    fun saveAiConfig(newConfig: AiProviderConfig, autoConnectNow: Boolean = true) {
        aiConfigStore.save(newConfig)
        viewModelScope.launch {
            _messages.emit("AI Agent set to ${newConfig.provider.label} (${newConfig.effectiveModel})")
            if (autoConnectNow && newConfig.autoConnect) {
                val status = aiMarketRepository.autoConnectAndFetchModels(newConfig)
                if (status.state == AiConnectionState.CONNECTED && status.activeModel.isNotBlank() && newConfig.modelName.isBlank()) {
                    aiConfigStore.updateActiveModel(status.activeModel)
                }
            }
        }
    }

    fun scheduleAutoConnect(draft: AiProviderConfig) {
        if (!draft.autoConnect) return
        if (draft.provider.requiresApiKey && draft.apiKey.trim().length < 8) return
        autoConnectJob?.cancel()
        autoConnectJob = viewModelScope.launch {
            delay(750L)
            aiConfigStore.save(draft)
            val status = aiMarketRepository.autoConnectAndFetchModels(draft)
            if (status.state == AiConnectionState.CONNECTED && status.activeModel.isNotBlank() && draft.modelName.isBlank()) {
                aiConfigStore.updateActiveModel(status.activeModel)
            }
        }
    }

    fun testAndSyncAiModels(draft: AiProviderConfig) {
        autoConnectJob?.cancel()
        aiConfigStore.save(draft)
        viewModelScope.launch {
            val status = aiMarketRepository.autoConnectAndFetchModels(draft)
            if (status.state == AiConnectionState.CONNECTED) {
                if (draft.modelName.isBlank() && status.activeModel.isNotBlank()) {
                    aiConfigStore.updateActiveModel(status.activeModel)
                }
                _messages.emit(status.message)
            } else if (status.state == AiConnectionState.ERROR) {
                _messages.emit(status.message)
            }
        }
    }

    fun switchAiModel(modelName: String) {
        val updated = aiMarketRepository.switchActiveModel(modelName)
        viewModelScope.launch {
            _messages.emit("Switched ${updated.provider.shortLabel} model to ${updated.effectiveModel}")
        }
    }

    fun buildBrokerOAuthUrl(broker: String, apiKey: String): String {
        val deltaGlobal = marketDataRepository.brokerSettings.value.deltaUseGlobal
        return resolveBrokerOAuthUrl(broker, apiKey, deltaGlobal)
    }

    fun onBrokerOAuthTokenCaptured(broker: String, token: String, feedToken: String?) {
        viewModelScope.launch {
            val current = marketDataRepository.brokerSettings.value
            val clean = token.trim()
            val updated = when (broker) {
                "upstox" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.UPSTOX_LIVE, true))
                        put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.UPSTOX_LIVE, true))
                        put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.UPSTOX_LIVE, true))
                    }
                    current.copy(upstoxAccessToken = clean, segmentConfigs = segs)
                }
                "kite" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.KITE_STUB, true))
                        put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.KITE_STUB, true))
                        put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.KITE_STUB, true))
                    }
                    current.copy(kiteAccessToken = clean, segmentConfigs = segs)
                }
                "dhan" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.DHAN_LIVE, true))
                        put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.DHAN_LIVE, true))
                        put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.DHAN_LIVE, true))
                    }
                    current.copy(dhanAccessToken = clean, segmentConfigs = segs)
                }
                "shoonya" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.SHOONYA_LIVE, true))
                        put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.SHOONYA_LIVE, true))
                        put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.SHOONYA_LIVE, true))
                    }
                    current.copy(shoonyaSessionToken = clean, segmentConfigs = segs)
                }
                "breeze" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.BREEZE_LIVE, true))
                        put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.BREEZE_LIVE, true))
                    }
                    current.copy(breezeSessionToken = clean, segmentConfigs = segs)
                }
                "delta" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.CRYPTO, SegmentFeedConfig(MarketSegment.CRYPTO, FeedType.DELTA_EXCHANGE_LIVE, true))
                    }
                    current.copy(deltaApiKey = clean, segmentConfigs = segs)
                }
                "deribit" -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.CRYPTO, SegmentFeedConfig(MarketSegment.CRYPTO, FeedType.DERIBIT_LIVE, true))
                    }
                    val parts = clean.split(":", limit = 2)
                    if (parts.size == 2) {
                        current.copy(deribitClientId = parts[0].trim(), deribitClientSecret = parts[1].trim(), segmentConfigs = segs)
                    } else {
                        current.copy(deribitClientId = clean, segmentConfigs = segs)
                    }
                }
                else -> {
                    val segs = current.segmentConfigs.toMutableMap().apply {
                        put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.ANGEL_ONE_LIVE, true))
                        put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.ANGEL_ONE_LIVE, true))
                        put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.ANGEL_ONE_LIVE, true))
                    }
                    current.copy(segmentConfigs = segs)
                }
            }
            marketDataRepository.updateBrokerSettings(updated)
            if (broker == "angel") {
                angelOnePriceFeed.adoptOAuthSession(updated, clean, feedToken)
            }
            marketDataRepository.reconnectActiveFeed()
            val suffix = if (!feedToken.isNullOrBlank()) " + feed token" else ""
            _messages.emit("${broker.uppercase(java.util.Locale.US)} login complete — token$suffix captured & live feed reconnecting")
        }
    }

    companion object {
        fun resolveBrokerOAuthUrl(
            broker: String,
            apiKey: String,
            deltaUseGlobal: Boolean = false
        ): String {
            val cleanKey = apiKey.trim()
            val encodedRedirect = URLEncoder.encode("paperpulse://broker-callback?broker=$broker", "UTF-8")
            val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
            return when (broker) {
                "angel" -> if (cleanKey.isNotEmpty()) {
                    "https://smartapi.angelbroking.com/publisher-login?api_key=$encodedKey&state=paperpulse"
                } else {
                    "https://smartapi.angelbroking.com/enable-totp"
                }
                "kite" -> if (cleanKey.isNotEmpty()) {
                    "https://kite.zerodha.com/connect/login?v=3&api_key=$encodedKey"
                } else {
                    "https://developers.kite.trade/"
                }
                "upstox" -> if (cleanKey.isNotEmpty()) {
                    "https://api.upstox.com/v2/login/authorization/dialog?response_type=code&client_id=$encodedKey&redirect_uri=$encodedRedirect"
                } else {
                    "https://account.upstox.com/developer/apps"
                }
                "dhan" -> "https://login.dhan.co/"
                "shoonya" -> "https://trade.shoonya.com/"
                "breeze" -> if (cleanKey.isNotEmpty()) {
                    "https://api.icicidirect.com/apiuser/login?api_key=$encodedKey"
                } else {
                    "https://api.icicidirect.com/apiuser/home"
                }
                "delta" -> if (deltaUseGlobal) {
                    "https://www.delta.exchange/app/account/manageapikeys"
                } else {
                    "https://india.delta.exchange/app/account/manageapikeys"
                }
                "deribit" -> "https://www.deribit.com/account/BTC/API"
                else -> "https://smartapi.angelbroking.com/"
            }
        }
    }

    fun toggleTradeNotifications(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateNotificationsEnabled(enabled)
            _messages.emit(if (enabled) "Trade activity notifications enabled" else "Trade activity notifications muted")
        }
    }

    fun toggleSignalNotifications(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateSignalNotificationsEnabled(enabled)
            _messages.emit(if (enabled) "Signal alerts enabled" else "Signal alerts muted")
        }
    }

    /** The library that draws the app's web charts; see [ChartLibrary]. */
    val chartLibrary: StateFlow<ChartLibrary> = prefsRepository.chartLibraryFlow
        .map { ChartLibrary.fromStored(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChartLibrary.DEFAULT)

    fun updateChartLibrary(library: ChartLibrary) {
        viewModelScope.launch {
            prefsRepository.updateChartLibrary(library.name)
            _messages.emit("Charts now drawn with ${library.label}")
        }
    }

    fun updateNotificationPreferences(updated: NotificationPreferences) {
        viewModelScope.launch {
            prefsRepository.updateNotificationPreferences(updated)
        }
    }

    fun resetNotificationPreferences() {
        viewModelScope.launch {
            prefsRepository.resetNotificationPreferences()
            _messages.emit("Notification preferences reset to defaults")
        }
    }

    fun updateAudioCueSettings(updated: AudioCueSettings) {
        viewModelScope.launch {
            prefsRepository.updateAudioCueSettings(updated)
        }
    }

    fun previewAudioCue(event: AudioCueEvent) {
        val current = uiState.value.audioCueSettings
        webAudioCueEngine.previewProfile(
            profile = current.profileFor(event),
            masterVolume = current.masterVolume
        )
    }

    fun resetAudioCueSettings() {
        viewModelScope.launch {
            prefsRepository.resetAudioCueSettings()
            _messages.emit("Audio cues reset to default Web Audio API presets")
        }
    }

    fun toggleFreePublicMarketFeed(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateUseFreePublicMarketFeed(enabled)
            _messages.emit(
                if (enabled) "Free Public NSE/BSE/MCX/Crypto quote feed enabled"
                else "Switched to offline simulated price generator"
            )
        }
    }

    fun addCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.addCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to add capital") }
        }
    }

    fun reduceCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.reduceCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to reduce capital") }
        }
    }

    fun addCryptoCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.addCryptoCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to add Crypto USD capital") }
        }
    }

    fun reduceCryptoCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.reduceCryptoCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to reduce Crypto USD capital") }
        }
    }

    fun testAngelOneConnection(settings: BrokerFeedSettings) {
        viewModelScope.launch {
            _angelDiagnosticState.value = true to "Testing Angel One REST login & SmartStream V2 handshake..."
            val result = angelOnePriceFeed.diagnoseConnection(settings)
            _angelDiagnosticState.value = false to result.summary
            if (result.connected) {
                val liveSegments = settings.segmentConfigs.toMutableMap().apply {
                    put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.ANGEL_ONE_LIVE, true))
                    put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.ANGEL_ONE_LIVE, true))
                    put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.ANGEL_ONE_LIVE, true))
                }
                marketDataRepository.updateBrokerSettings(settings.copy(segmentConfigs = liveSegments))
                _messages.emit("Angel One verified & saved — connecting NSE/BSE/MCX live")
            }
        }
    }

    fun saveSlippageAndCharges(slippageBps: Int, flatBrokerage: BigDecimal, cryptoFeePct: BigDecimal) {
        viewModelScope.launch {
            prefsRepository.updateSlippageBps(slippageBps)
            prefsRepository.updateCharges(flatBrokerage, cryptoFeePct)
            _messages.emit("Saved slippage & simulated charge settings")
        }
    }

    fun updateRiskGuardrailConfig(updated: RiskGuardrailConfig) {
        viewModelScope.launch {
            prefsRepository.updateRiskGuardrailConfig(updated)
        }
    }

    fun grantRiskGuardrailOverride15m() {
        viewModelScope.launch {
            prefsRepository.grantRiskGuardrailOverride(15)
            _messages.emit("15-minute Daily Risk Guardrail override granted")
        }
    }

    fun clearRiskGuardrailOverride() {
        viewModelScope.launch {
            prefsRepository.clearRiskGuardrailOverride()
            _messages.emit("Daily Risk Guardrail lock restored")
        }
    }

    fun updateCustomSquareOffConfig(updated: CustomSquareOffConfig) {
        viewModelScope.launch {
            prefsRepository.updateCustomSquareOffConfig(updated)
            _messages.emit(
                if (updated.enabled) {
                    "Custom auto square-off: ${updated.formatEqLabel()} Eq • ${updated.formatOptLabel()}"
                } else {
                    "Auto square-off reset to exchange default (15:15 Eq • 15:40 Opt)"
                }
            )
        }
    }

    fun updateChallengeBookConfig(updated: ChallengeBookConfig) {
        viewModelScope.launch {
            prefsRepository.updateChallengeBookConfig(updated)
        }
    }

    fun setFeedForSegment(segment: MarketSegment, feedType: FeedType) {
        marketDataRepository.setFeedForSegment(segment, feedType)
        viewModelScope.launch {
            _messages.emit("${segment.label} switched to ${feedType.label}")
        }
    }

    fun toggleSegmentEnabled(segment: MarketSegment, currentConfig: SegmentFeedConfig) {
        if (currentConfig.isEnabled) {
            val updated = marketDataRepository.brokerSettings.value.segmentConfigs.toMutableMap()
            updated[segment] = currentConfig.copy(isEnabled = false)
            viewModelScope.launch {
                marketDataRepository.updateBrokerSettings(
                    marketDataRepository.brokerSettings.value.copy(segmentConfigs = updated)
                )
                _messages.emit("${segment.label} feed disabled")
            }
        } else {
            viewModelScope.launch {
                marketDataRepository.reconnectSegment(segment)
                _messages.emit("${segment.label} feed enabled")
            }
        }
    }

    fun enableLiveForAllSupportedSegments(draftSettings: BrokerFeedSettings? = null) {
        viewModelScope.launch {
            if (draftSettings != null) {
                val liveSegments = draftSettings.segmentConfigs.toMutableMap().apply {
                    put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.ANGEL_ONE_LIVE, true))
                    put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.ANGEL_ONE_LIVE, true))
                    put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.ANGEL_ONE_LIVE, true))
                    put(MarketSegment.CRYPTO, SegmentFeedConfig(MarketSegment.CRYPTO, FeedType.BINANCE_LIVE, true))
                    put(MarketSegment.US_STOCK, SegmentFeedConfig(MarketSegment.US_STOCK, FeedType.US_STOCKS_LIVE, true))
                    put(MarketSegment.FOREX, SegmentFeedConfig(MarketSegment.FOREX, FeedType.FOREX_LIVE, true))
                }
                marketDataRepository.updateBrokerSettings(draftSettings.copy(segmentConfigs = liveSegments))
            } else {
                marketDataRepository.enableLiveForAllSupportedSegments()
            }
            _messages.emit("Enabled Angel One (NSE/BSE/MCX) + Binance L2 (Crypto) + US/FX Public Feeds")
        }
    }

    fun saveBrokerCredentials(settings: BrokerFeedSettings) {
        viewModelScope.launch {
            val targetSegments = if (settings.hasAngelOneCredentials()) {
                settings.segmentConfigs.toMutableMap().apply {
                    listOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX).forEach { seg ->
                        val cur = get(seg)
                        if (cur == null || cur.feedType == FeedType.SIMULATED || !cur.isEnabled) {
                            put(seg, SegmentFeedConfig(seg, FeedType.ANGEL_ONE_LIVE, true))
                        }
                    }
                }
            } else {
                settings.segmentConfigs
            }
            marketDataRepository.updateBrokerSettings(settings.copy(segmentConfigs = targetSegments))
            _messages.emit("Saved encrypted broker credentials & refreshed feeds")
        }
    }

    fun switchSuspendedToSimulated() {
        viewModelScope.launch {
            marketDataRepository.setActiveFeed(FeedType.SIMULATED)
            _messages.emit("Switched suspended segments to Simulated Feed")
        }
    }

    fun reconnectFeed() {
        viewModelScope.launch {
            marketDataRepository.reconnectActiveFeed()
            _messages.emit("Reconnecting active live segment feeds...")
        }
    }

    fun nudgeSymbol(symbol: String, percentDelta: BigDecimal) {
        viewModelScope.launch {
            marketDataRepository.nudgePrice(symbol, percentDelta)
            _messages.emit("Nudged $symbol by $percentDelta%")
        }
    }

    fun triggerSquareOff() {
        viewModelScope.launch {
            val count = tradingRepository.triggerSimulatedSquareOff()
            _messages.emit("Intraday Square-Off (15:15 Eq/Fut • 15:40 Opt) completed ($count position(s) closed)")
        }
    }

    fun resetAccount(
        newCapital: BigDecimal = BigDecimal("1000000.00"),
        newCryptoCapital: BigDecimal = BigDecimal("10000.00")
    ) {
        viewModelScope.launch {
            tradingRepository.resetPaperAccount(newCapital, newCryptoCapital)
            _messages.emit("Paper account reset: India ${RiskMath.formatPortfolioInr(newCapital)} • Crypto ${RiskMath.formatPortfolioUsd(newCryptoCapital)}")
        }
    }

    fun updateTelegramSettings(enabled: Boolean, botToken: String, chatId: String) {
        viewModelScope.launch {
            val current = marketDataRepository.brokerSettings.value
            marketDataRepository.updateBrokerSettings(
                current.copy(
                    telegramAlertsEnabled = enabled,
                    telegramBotToken = botToken.trim(),
                    telegramChatId = chatId.trim()
                )
            )
            _messages.emit(if (enabled) "Telegram Big 10 alerts saved & enabled." else "Telegram alerts saved (paused).")
        }
    }

    fun sendTestTelegramAlert(botToken: String, chatId: String) {
        viewModelScope.launch {
            val cfg = TelegramAlertConfig(enabled = true, botToken = botToken.trim(), chatId = chatId.trim())
            telegramAlertClient.sendAlert(
                config = cfg,
                title = "Test Connection OK",
                body = "Big 3, Big 10 Conviction, Trap Divergence & Cross-Market Radar alerts are active."
            ).onSuccess {
                _messages.emit("Test Telegram alert sent successfully!")
            }.onFailure { err ->
                _messages.emit(err.message ?: "Telegram test failed.")
            }
        }
    }

    private data class LiveFeedSnapshot(
        val settings: BrokerFeedSettings,
        val segConfigs: Map<MarketSegment, SegmentFeedConfig>,
        val feedMap: Map<FeedType, LiveConnectionStatus>,
        val connStatus: LiveConnectionStatus,
        val statusMsg: String
    )

    private data class SafetyAndCapitalSnapshot(
        val statuses: Map<MarketSegment, SegmentFeedStatus>,
        val suspended: Boolean,
        val bannerMsg: String,
        val account: AccountState,
        val capitalTransactions: List<CapitalTransaction>
    )

    private data class ConfigAndAudioSnapshot(
        val config: TradingConfig,
        val aiConfig: AiProviderConfig,
        val aiStatus: AiConnectionStatus,
        val audioSettings: AudioCueSettings,
        val audioStatus: String,
        val notificationPreferences: NotificationPreferences
    )

    private data class GuardrailAndDiagSnapshot(
        val angelDiagnosticLoading: Boolean,
        val angelDiagnosticResult: String?,
        val riskGuardrailConfig: RiskGuardrailConfig,
        val indiaGuardrailStatus: RiskGuardrailStatus,
        val cryptoGuardrailStatus: RiskGuardrailStatus,
        val customSquareOff: CustomSquareOffConfig,
        val challengeBook: ChallengeBookConfig
    )
}
