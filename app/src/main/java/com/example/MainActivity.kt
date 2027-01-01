package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.rounded.ViewQuilt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.ai.configureAppCheck
import com.example.data.ai.hasAppCheckDebugToken
import com.example.data.engine.ExecutionEngine
import com.example.data.market.MarketIntelligenceRepository
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.market.MarketSentimentCalculator
import com.example.domain.market.MarketSentimentSnapshot
import com.example.domain.model.Instrument
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderStatus
import com.example.domain.voice.ParsedVoiceOrder
import com.example.ui.components.GlobalAppToolId
import com.example.ui.components.GlobalHotkeyGuard
import com.example.ui.components.GlobalSearchSheet
import com.example.ui.components.KeyboardHotkeysDialog
import com.example.ui.components.LocalGlobalHotkeyGuard
import com.example.ui.components.MarketSentimentDashboardBar
import com.example.ui.components.MarketSentimentDetailDialog
import com.example.ui.components.VoiceOrderBottomSheet
import com.example.ui.components.VoiceOrderExecutionFeedback
import com.example.ui.components.observeGlobalImeVisibility
import com.example.ui.navigation.ChartRoute
import com.example.ui.navigation.DualScalpChartRoute
import com.example.ui.navigation.FeedSettingsRoute
import com.example.ui.navigation.GlobalInstrumentDetailRoute
import com.example.ui.navigation.GoChartingRoute
import com.example.ui.navigation.HeatmapsRoute
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.navigation.JournalRoute
import com.example.ui.navigation.SetupsRoute
import com.example.ui.navigation.LipiScriptRoute
import com.example.ui.navigation.MarketPulseRoute
import com.example.ui.navigation.MultiChartRoute
import com.example.ui.navigation.EconomicCalendarRoute
import com.example.ui.navigation.NewsRoute
import com.example.ui.navigation.OptionChainRoute
import com.example.ui.navigation.OrdersRoute
import com.example.ui.navigation.PositionsRoute
import com.example.ui.navigation.QuantDeskRoute
import com.example.ui.navigation.SignalsRoute
import com.example.ui.navigation.SpreadChartRoute
import com.example.ui.navigation.StrategyCoachesRoute
import com.example.ui.navigation.StrategyWorkbenchRoute
import com.example.domain.hub.ToolDestination
import com.example.ui.navigation.BrokerRouterRoute
import com.example.ui.navigation.NseEodDeskRoute
import com.example.ui.navigation.OptionsClubRoute
import com.example.ui.navigation.ResearchScreenerRoute
import com.example.ui.navigation.StudyHubRoute
import com.example.ui.navigation.ToolHubRoute
import com.example.ui.screens.hub.OptionsClubScreen
import com.example.ui.screens.hub.StudyHubScreen
import com.example.ui.screens.hub.ToolHubScreen
import com.example.ui.screens.market.NseEodDeskScreen
import com.example.ui.screens.screener.ResearchScreenerScreen
import com.example.ui.screens.settings.BrokerRouterScreen
import androidx.navigation.toRoute
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.School
import com.example.ui.navigation.WatchlistRoute
import com.example.ui.screens.chart.ChartScreen
import com.example.ui.screens.chart.DualScalpChartScreen
import com.example.ui.screens.chart.GoChartingScreen
import com.example.ui.screens.chart.LipiScriptStudioScreen
import com.example.ui.screens.chart.MultiChartScreen
import com.example.ui.screens.chart.SpreadChartScreen
import com.example.ui.screens.coach.AiStrategyCoachesScreen
import com.example.ui.screens.strategy.StrategyWorkbenchScreen
import com.example.ui.screens.detail.InstrumentDetailScreen
import com.example.ui.screens.heatmaps.HeatmapsScreen
import com.example.ui.screens.journal.JournalScreen
import com.example.ui.screens.setups.SetupsScreen
import com.example.ui.screens.market.GlobalInstrumentDetailScreen
import com.example.ui.screens.market.MarketPulseScreen
import com.example.ui.screens.calendar.EconomicCalendarScreen
import com.example.ui.screens.news.MarketNewsScreen
import com.example.ui.screens.optionchain.OptionChainScreen
import com.example.ui.screens.orders.OrdersScreen
import com.example.ui.screens.positions.PositionsScreen
import com.example.ui.screens.quant.QuantDeskScreen
import com.example.ui.screens.settings.FeedSettingsScreen
import com.example.ui.screens.signals.SignalsScreen
import com.example.ui.screens.watchlist.WatchlistScreen
import com.example.ui.components.RuVaiRaSplashOverlay
import com.example.ui.theme.PaperPulseTheme
import com.example.ui.screens.chart.ChartLibrary
import com.example.ui.screens.chart.LocalChartLibrary
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class TradingHotkey {
    BUY,
    SELL,
    VOICE,
    CHART,
    SHOW_HELP,
    TAB_1,
    TAB_2,
    TAB_3,
    TAB_4,
    TAB_5,
    TAB_6
}

data class ShellBadgeState(
    val openPositionsCount: Int = 0,
    val pendingOrdersCount: Int = 0,
    val activeSignalsCount: Int = 0,
    val openSetupsCount: Int = 0
)

@HiltViewModel
class MainShellViewModel @Inject constructor(
    private val tradingRepository: TradingRepository,
    marketDataRepository: MarketDataRepository,
    private val marketIntelligenceRepository: MarketIntelligenceRepository,
    signalRepository: SignalRepository,
    setupTrackerRepository: com.example.data.scan.SetupTrackerRepository,
    executionEngine: ExecutionEngine,
    priceAlertRepository: com.example.data.alerts.PriceAlertRepository,
    private val googleAuthManager: com.example.data.cloud.GoogleAuthManager,
    private val cloudBackupRepository: com.example.data.cloud.CloudBackupRepository
) : ViewModel() {
    val engineEvents = executionEngine.engineEvents
    val priceAlertEvents = priceAlertRepository.triggeredEvents
    val cloudSyncSummary: StateFlow<com.example.data.cloud.CloudSyncSummary> = cloudBackupRepository.syncSummary
    private val _cloudAuthBusy = MutableStateFlow(false)
    val cloudAuthBusy: StateFlow<Boolean> = _cloudAuthBusy.asStateFlow()

    val instruments: StateFlow<List<Instrument>> = marketDataRepository.instruments
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val marketSentiment: StateFlow<MarketSentimentSnapshot> = marketIntelligenceRepository.stocks
        .map { stocks -> MarketSentimentCalculator.compute(stocks) }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = MarketSentimentCalculator.compute(marketIntelligenceRepository.stocks.value)
        )

    val isRefreshingSentiment: StateFlow<Boolean> = marketIntelligenceRepository.isRefreshing
    val sentimentSyncLabel: StateFlow<String> = marketIntelligenceRepository.lastSyncLabel

    private fun isAppStarted(): Boolean = runCatching {
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    }.getOrDefault(true)

    init {
        viewModelScope.launch(Dispatchers.Default) {
            marketDataRepository.instruments
                .conflate()
                .collect { liveList ->
                    if (liveList.isNotEmpty() && isAppStarted()) {
                        marketIntelligenceRepository.mergeWatchlistInstruments(liveList)
                    }
                    delay(3_000L)
                }
        }
    }

    private val _activeSymbol = MutableStateFlow("RELIANCE")
    val activeSymbol: StateFlow<String> = _activeSymbol.asStateFlow()

    private val _voiceOrderFeedback = MutableStateFlow<VoiceOrderExecutionFeedback>(VoiceOrderExecutionFeedback.Idle)
    val voiceOrderFeedback: StateFlow<VoiceOrderExecutionFeedback> = _voiceOrderFeedback.asStateFlow()

    val badges: StateFlow<ShellBadgeState> = combine(
        tradingRepository.positions,
        tradingRepository.orders,
        signalRepository.activeSignals,
        setupTrackerRepository.openSetups
    ) { positions, orders, signals, openSetups ->
        ShellBadgeState(
            openPositionsCount = positions.size,
            pendingOrdersCount = orders.count { it.status == OrderStatus.PENDING },
            activeSignalsCount = signals.size,
            openSetupsCount = openSetups.count {
                it.tier == com.example.domain.score.SetupTier.SNIPER ||
                    it.tier == com.example.domain.score.SetupTier.HERO_ZERO
            }
        )
    }.conflate().flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ShellBadgeState()
    )

    fun refreshMarketSentiment() {
        viewModelScope.launch {
            marketIntelligenceRepository.refreshAll()
        }
    }

    fun setActiveSymbol(symbol: String) {
        if (symbol.isNotBlank()) {
            _activeSymbol.value = symbol
        }
    }

    fun resetVoiceOrderFeedback() {
        _voiceOrderFeedback.value = VoiceOrderExecutionFeedback.Idle
    }

    fun placeVoiceOrder(order: ParsedVoiceOrder) {
        _voiceOrderFeedback.value = VoiceOrderExecutionFeedback.Submitting
        viewModelScope.launch {
            val result = tradingRepository.placeOrder(order.toPlacementRequest())
            result.fold(
                onSuccess = { msg ->
                    _activeSymbol.value = order.instrument.symbol
                    _voiceOrderFeedback.value = VoiceOrderExecutionFeedback.Confirmed(msg)
                },
                onFailure = { err ->
                    _voiceOrderFeedback.value = VoiceOrderExecutionFeedback.Rejected(
                        err.message ?: "Unable to place voice order"
                    )
                }
            )
        }
    }

    fun signInCloudWithGoogle(activityContext: android.content.Context) {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch {
            _cloudAuthBusy.value = true
            try {
                val res = googleAuthManager.signInInteractive(activityContext)
                res.onSuccess {
                    cloudBackupRepository.syncUserProfile()
                }.onFailure { err ->
                    cloudBackupRepository.reportError(err.message ?: "Google sign-in failed")
                }
            } finally {
                _cloudAuthBusy.value = false
            }
        }
    }

    fun switchCloudGoogleAccount(activityContext: android.content.Context) {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch {
            _cloudAuthBusy.value = true
            try {
                val res = googleAuthManager.switchAccount(activityContext)
                res.onSuccess {
                    cloudBackupRepository.syncUserProfile()
                }.onFailure { err ->
                    cloudBackupRepository.reportError(err.message ?: "Google account switch failed")
                }
            } finally {
                _cloudAuthBusy.value = false
            }
        }
    }

    fun signOutCloud() {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch {
            _cloudAuthBusy.value = true
            try {
                googleAuthManager.signOut()
            } finally {
                _cloudAuthBusy.value = false
            }
        }
    }

    fun backupToCloud(profileName: String) {
        viewModelScope.launch { cloudBackupRepository.backupAllLocalData(profileName) }
    }

    fun restoreFromCloud() {
        viewModelScope.launch { cloudBackupRepository.restoreFromCloud() }
    }

    fun activateCloudProfile(profile: com.example.data.cloud.StrategySyncProfileDoc) {
        viewModelScope.launch { cloudBackupRepository.activateCloudProfile(profile) }
    }

    fun setAutoCloudSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { cloudBackupRepository.setAutoSyncEnabled(enabled) }
    }
}

private data class TopLevelDestination(
    val label: String,
    val route: Any,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var credentialsStore: Lazy<com.example.data.feed.live.SecureBrokerCredentialsStore>

    @Inject
    lateinit var marketDataRepository: Lazy<com.example.data.repository.MarketDataRepository>

    @Inject
    lateinit var aiMarketRepository: Lazy<com.example.data.ai.AiMarketRepository>

    @Inject
    lateinit var preferencesRepository: com.example.data.repository.TradingPreferencesRepository

    private var brokerCallbackMessage by mutableStateOf<String?>(null)
    private val _hotkeyEvents = MutableSharedFlow<TradingHotkey>(extraBufferCapacity = 8)
    private val hotkeyGuard = GlobalHotkeyGuard()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Configure Firebase App Check synchronously with the launch intent before setContent,
        // ViewModels, or any Firebase operations can initialize FirebaseAppCheck.
        configureAppCheck(this, intent)
        lifecycleScope.launch(Dispatchers.IO) {
            // Defer the background AI connectivity warm-up off the Main Thread so initial frame
            // rendering stays responsive while App Check is already configured above.
            delay(1200L)
            val repo = aiMarketRepository.get()
            val cfg = repo.activeConfig.value
            val needsDebugToken = BuildConfig.DEBUG &&
                cfg.provider == com.example.data.ai.AiProvider.FIREBASE_AI_LOGIC &&
                !hasAppCheckDebugToken(this@MainActivity, intent)
            if (needsDebugToken) {
                android.util.Log.w(
                    "MainActivity",
                    "Skipping background AI auto-connect: waiting for FIREBASE_APPCHECK_DEBUG_TOKEN intent extra."
                )
            } else if (cfg.autoConnect && (!cfg.provider.requiresApiKey || cfg.apiKey.isNotBlank())) {
                repo.autoConnectAndFetchModels(cfg, isBackgroundAutoConnect = true)
            }
        }
        handleBrokerDeepLink(intent)
        enableEdgeToEdge()
        setContent {
            // Persisted so the chosen scheme survives process death and app restarts;
            // rememberSaveable only kept it for the lifetime of a single launch.
            val isDarkTheme by preferencesRepository.darkThemeFlow
                .collectAsStateWithLifecycle(initialValue = true)
            val chartLibraryName by preferencesRepository.chartLibraryFlow
                .collectAsStateWithLifecycle(initialValue = null)
            PaperPulseTheme(darkTheme = isDarkTheme) {
                // Asked for once, at launch, because the setup alerts are the app's main output
                // when it is not on screen. The permission was only ever requested from the
                // Signals screen and the price-alert sheet, so a user who never opened either had
                // POST_NOTIFICATIONS denied by default on Android 13+ — and
                // TradeNotificationManager.post() returns silently without it. Every background
                // scan would find setups and none of them would ever reach the phone.
                RequestNotificationPermissionOnce()
                CompositionLocalProvider(
                    LocalGlobalHotkeyGuard provides hotkeyGuard,
                    // Every web chart reads the library chosen in Settings from here.
                    LocalChartLibrary provides ChartLibrary.fromStored(chartLibraryName)
                ) {
                    var showSplash by rememberSaveable { mutableStateOf(true) }
                    Box(modifier = Modifier.fillMaxSize()) {
                        PaperPulseApp(
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = {
                                lifecycleScope.launch { preferencesRepository.updateDarkTheme(!isDarkTheme) }
                            },
                            brokerCallbackMessage = brokerCallbackMessage,
                            onConsumeBrokerMessage = { brokerCallbackMessage = null },
                            hotkeyEvents = _hotkeyEvents.asSharedFlow(),
                            hotkeyGuard = hotkeyGuard
                        )
                        RuVaiRaSplashOverlay(
                            visible = showSplash,
                            onDismiss = { showSplash = false }
                        )
                    }
                }
            }
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
            return super.onKeyUp(keyCode, event)
        }
        // Never intercept mobile soft-keyboard / virtual-keyboard key events (e.g. typing 1-5 in SL/Target/Price inputs)
        val isSoftOrVirtualKeyboard =
            (event.flags and KeyEvent.FLAG_SOFT_KEYBOARD) != 0 ||
                event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD ||
                event.deviceId <= 0 ||
                !event.isFromSource(InputDevice.SOURCE_KEYBOARD)
        if (isSoftOrVirtualKeyboard) {
            return super.onKeyUp(keyCode, event)
        }
        // Never fire single-key hotkeys while the on-screen keyboard (IME) is visible
        val imeVisible = ViewCompat.getRootWindowInsets(window.decorView)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (imeVisible) {
            return super.onKeyUp(keyCode, event)
        }
        // Never fire single-key hotkeys while any text field is focused or accepting input
        val imm = getSystemService(InputMethodManager::class.java)
        if (imm?.isAcceptingText == true || currentFocus?.onCheckIsTextEditor() == true) {
            return super.onKeyUp(keyCode, event)
        }
        // Never fire while on a secondary route (Order Ticket, Chart, Settings), modal, or focused Compose text input
        if (hotkeyGuard.isSuppressed) {
            return super.onKeyUp(keyCode, event)
        }
        val hotkey = when (keyCode) {
            KeyEvent.KEYCODE_B -> TradingHotkey.BUY
            KeyEvent.KEYCODE_S -> TradingHotkey.SELL
            KeyEvent.KEYCODE_V -> TradingHotkey.VOICE
            KeyEvent.KEYCODE_C -> TradingHotkey.CHART
            KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_SLASH -> TradingHotkey.SHOW_HELP
            KeyEvent.KEYCODE_1 -> TradingHotkey.TAB_1
            KeyEvent.KEYCODE_2 -> TradingHotkey.TAB_2
            KeyEvent.KEYCODE_3 -> TradingHotkey.TAB_3
            KeyEvent.KEYCODE_4 -> TradingHotkey.TAB_4
            KeyEvent.KEYCODE_5 -> TradingHotkey.TAB_5
            KeyEvent.KEYCODE_6 -> TradingHotkey.TAB_6
            else -> null
        }
        if (hotkey != null) {
            _hotkeyEvents.tryEmit(hotkey)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("FIREBASE_APPCHECK_DEBUG_TOKEN")) {
            configureAppCheck(this, intent)
            lifecycleScope.launch(Dispatchers.IO) {
                val repo = aiMarketRepository.get()
                val cfg = repo.activeConfig.value
                val status = repo.connectionStatus.value.state
                if (cfg.provider == com.example.data.ai.AiProvider.FIREBASE_AI_LOGIC &&
                    cfg.autoConnect &&
                    (status == com.example.data.ai.AiConnectionState.ERROR || status == com.example.data.ai.AiConnectionState.IDLE)
                ) {
                    repo.autoConnectAndFetchModels(cfg, isBackgroundAutoConnect = true)
                }
            }
        }
        handleBrokerDeepLink(intent)
    }

    private fun handleBrokerDeepLink(intent: android.content.Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "paperpulse" || data.host != "broker-callback") return
        val broker = data.getQueryParameter("broker")?.lowercase().orEmpty()
        val authToken = data.getQueryParameter("auth_token")
            ?: data.getQueryParameter("access_token")
            ?: data.getQueryParameter("request_token")
            ?: data.getQueryParameter("code")
        val clientCode = data.getQueryParameter("client_code") ?: data.getQueryParameter("clientcode")
        if (authToken.isNullOrBlank()) return

        lifecycleScope.launch(Dispatchers.IO) {
            val store = credentialsStore.get()
            val current = store.awaitLoaded()
            val updated = when {
                broker.contains("upstox") -> current.copy(upstoxAccessToken = authToken)
                broker.contains("kite") || broker.contains("zerodha") -> current.copy(kiteAccessToken = authToken)
                else -> current.copy(
                    angelOneClientCode = clientCode?.takeIf { it.isNotBlank() } ?: current.angelOneClientCode
                )
            }
            store.updateSettings(updated)
            withContext(Dispatchers.Main) {
                brokerCallbackMessage = "Broker login callback received (${broker.ifBlank { "Live Feed" }}) — token saved"
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaperPulseApp(
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    brokerCallbackMessage: String? = null,
    onConsumeBrokerMessage: () -> Unit = {},
    hotkeyEvents: Flow<TradingHotkey> = emptyFlow(),
    hotkeyGuard: GlobalHotkeyGuard = remember { GlobalHotkeyGuard() },
    shellViewModel: MainShellViewModel = hiltViewModel()
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val badges by shellViewModel.badges.collectAsStateWithLifecycle()
    val activeSymbol by shellViewModel.activeSymbol.collectAsStateWithLifecycle()
    val voiceOrderFeedback by shellViewModel.voiceOrderFeedback.collectAsStateWithLifecycle()
    val marketSentiment by shellViewModel.marketSentiment.collectAsStateWithLifecycle()
    val isRefreshingSentiment by shellViewModel.isRefreshingSentiment.collectAsStateWithLifecycle()
    val sentimentSyncLabel by shellViewModel.sentimentSyncLabel.collectAsStateWithLifecycle()
    val cloudSyncSummary by shellViewModel.cloudSyncSummary.collectAsStateWithLifecycle()
    val cloudAuthBusy by shellViewModel.cloudAuthBusy.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var showVoiceModal by rememberSaveable { mutableStateOf(false) }
    var showHotkeysDialog by rememberSaveable { mutableStateOf(false) }
    var showSentimentDialog by rememberSaveable { mutableStateOf(false) }
    var showTopOverflowSheet by rememberSaveable { mutableStateOf(false) }
    var pendingSignalsTabKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showCloudSyncSheet by rememberSaveable { mutableStateOf(false) }
    var showGlobalSearchSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        shellViewModel.engineEvents.collect { msg ->
            launch { snackbarHostState.showSnackbar(msg) }
        }
    }

    LaunchedEffect(Unit) {
        shellViewModel.priceAlertEvents.collect { alertEvent ->
            launch {
                val res = snackbarHostState.showSnackbar(
                    message = "Alert: ${alertEvent.message}",
                    actionLabel = "Trade",
                    duration = SnackbarDuration.Long
                )
                if (res == SnackbarResult.ActionPerformed && !hotkeyGuard.isNavigationLocked) {
                    shellViewModel.setActiveSymbol(alertEvent.alert.symbol)
                    navController.navigate(InstrumentDetailRoute(alertEvent.alert.symbol))
                }
            }
        }
    }

    LaunchedEffect(brokerCallbackMessage) {
        brokerCallbackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            onConsumeBrokerMessage()
        }
    }

    val destinations = remember {
        listOf(
            TopLevelDestination(
                label = "Watchlist",
                route = WatchlistRoute,
                selectedIcon = Icons.AutoMirrored.Filled.TrendingUp,
                unselectedIcon = Icons.AutoMirrored.Outlined.TrendingUp,
                testTag = "nav_watchlist"
            ),
            TopLevelDestination(
                label = "Signals",
                route = SignalsRoute,
                selectedIcon = Icons.Filled.Bolt,
                unselectedIcon = Icons.Outlined.Bolt,
                testTag = "nav_signals"
            ),
            TopLevelDestination(
                label = "Positions",
                route = PositionsRoute,
                selectedIcon = Icons.Filled.AccountBalanceWallet,
                unselectedIcon = Icons.Outlined.AccountBalanceWallet,
                testTag = "nav_positions"
            ),
            TopLevelDestination(
                label = "Orders",
                route = OrdersRoute,
                selectedIcon = Icons.AutoMirrored.Filled.ReceiptLong,
                unselectedIcon = Icons.AutoMirrored.Outlined.ReceiptLong,
                testTag = "nav_orders"
            ),
            TopLevelDestination(
                label = "Journal",
                route = JournalRoute,
                selectedIcon = Icons.Filled.Book,
                unselectedIcon = Icons.Outlined.Book,
                testTag = "nav_journal"
            )
        )
    }

    val showTopLevelChrome = currentDestination?.let { dest ->
        dest.hasRoute<WatchlistRoute>() ||
            dest.hasRoute<HeatmapsRoute>() ||
            dest.hasRoute<SignalsRoute>() ||
            dest.hasRoute<PositionsRoute>() ||
            dest.hasRoute<OrdersRoute>() ||
            dest.hasRoute<JournalRoute>() ||
            dest.hasRoute<SetupsRoute>()
    } ?: true

    val isImeVisible = observeGlobalImeVisibility(hotkeyGuard)
    val guardState by hotkeyGuard.state.collectAsStateWithLifecycle()

    SideEffect {
        hotkeyGuard.isRouteOrModalSuppressed =
            !showTopLevelChrome || showVoiceModal || showHotkeysDialog || showSentimentDialog || showTopOverflowSheet || showCloudSyncSheet || showGlobalSearchSheet
    }

    val navigateTopLevel: (Any, Boolean) -> Unit = { target, force ->
        // Keyboard-aware navigation lock: never switch bottom tabs while soft keyboard is open,
        // a price input is focused, or an order/SL/Target modal is open (unless explicitly forced after order submit).
        if (force || !hotkeyGuard.isNavigationLocked) {
            navController.navigate(target) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(hotkeyEvents) {
        hotkeyEvents.collect { hotkey ->
            if (hotkeyGuard.isSuppressed) return@collect
            val currentSym = shellViewModel.activeSymbol.value
            when (hotkey) {
                TradingHotkey.BUY -> {
                    showVoiceModal = false
                    showHotkeysDialog = false
                    navController.navigate(
                        InstrumentDetailRoute(
                            symbol = currentSym,
                            prefillSide = OrderSide.BUY.name
                        )
                    )
                    launch { snackbarHostState.showSnackbar("Hotkey [B]: BUY $currentSym") }
                }
                TradingHotkey.SELL -> {
                    showVoiceModal = false
                    showHotkeysDialog = false
                    navController.navigate(
                        InstrumentDetailRoute(
                            symbol = currentSym,
                            prefillSide = OrderSide.SELL.name
                        )
                    )
                    launch { snackbarHostState.showSnackbar("Hotkey [S]: SELL $currentSym") }
                }
                TradingHotkey.VOICE -> {
                    showHotkeysDialog = false
                    shellViewModel.resetVoiceOrderFeedback()
                    showVoiceModal = true
                }
                TradingHotkey.CHART -> {
                    showVoiceModal = false
                    showHotkeysDialog = false
                    navController.navigate(ChartRoute(currentSym))
                }
                TradingHotkey.SHOW_HELP -> {
                    showHotkeysDialog = !showHotkeysDialog
                }
                TradingHotkey.TAB_1 -> navigateTopLevel(WatchlistRoute, false)
                TradingHotkey.TAB_2 -> navigateTopLevel(SignalsRoute, false)
                TradingHotkey.TAB_3 -> navigateTopLevel(PositionsRoute, false)
                TradingHotkey.TAB_4 -> navigateTopLevel(OrdersRoute, false)
                TradingHotkey.TAB_5 -> navigateTopLevel(JournalRoute, false)
                TradingHotkey.TAB_6 -> navigateTopLevel(HeatmapsRoute, false)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 640.dp
        val showPaperBadge = maxWidth >= 400.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (showTopLevelChrome) {
                    Column {
                        TopAppBar(
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Image(
                                        painter = painterResource(id = R.drawable.ruvaira_icon_mark),
                                        contentDescription = "RuVaiRa Fintech Logo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .testTag("topbar_app_logo")
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = "RuVaiRa Fintech",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "Vivekena Vriddhih",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (showPaperBadge) {
                                        Surface(
                                            modifier = Modifier.padding(start = 6.dp),
                                            shape = MaterialTheme.shapes.extraSmall,
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = "PAPER",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { showGlobalSearchSheet = true },
                                    modifier = Modifier.testTag("topbar_global_search_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = "Global Search across Symbols and Tools"
                                    )
                                }
                                IconButton(
                                    onClick = { navController.navigate(DualScalpChartRoute(activeSymbol)) },
                                    modifier = Modifier.testTag("topbar_dual_scalp_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Splitscreen,
                                        contentDescription = "Dual Spot + Option Scalp"
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        shellViewModel.resetVoiceOrderFeedback()
                                        showVoiceModal = true
                                    },
                                    modifier = Modifier.testTag("topbar_voice_order_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Mic,
                                        contentDescription = "Voice Command Order"
                                    )
                                }
                                if (useRail) {
                                    IconButton(
                                        onClick = { navController.navigate(ToolHubRoute()) },
                                        modifier = Modifier.testTag("topbar_tool_hub_button")
                                    ) {
                                        Icon(Icons.Rounded.Apps, contentDescription = "All Tools Hub")
                                    }
                                    IconButton(
                                        onClick = { showHotkeysDialog = true },
                                        modifier = Modifier.testTag("topbar_hotkeys_button")
                                    ) {
                                        Icon(Icons.Rounded.Keyboard, contentDescription = "Trading Keyboard Shortcuts")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(StudyHubRoute()) },
                                        modifier = Modifier.testTag("topbar_study_hub_button")
                                    ) {
                                        Icon(Icons.Rounded.School, contentDescription = "Calculators, zone scan and lessons")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(StrategyCoachesRoute) },
                                        modifier = Modifier.testTag("topbar_ai_coaches_button")
                                    ) {
                                        Icon(Icons.Rounded.Psychology, contentDescription = "AI Strategy Coaches")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(StrategyWorkbenchRoute) },
                                        modifier = Modifier.testTag("topbar_strategy_workbench_button")
                                    ) {
                                        Icon(Icons.Rounded.Science, contentDescription = "Strategy Workbench")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(MarketPulseRoute(initialTab = 0)) },
                                        modifier = Modifier.testTag("topbar_market_pulse_button")
                                    ) {
                                        Icon(Icons.Rounded.Insights, contentDescription = "Market Pulse")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(OptionChainRoute("NIFTY")) },
                                        modifier = Modifier.testTag("topbar_option_chain_button")
                                    ) {
                                        Icon(Icons.Rounded.GridOn, contentDescription = "Options, Basket & Scalper Pro")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(GoChartingRoute(activeSymbol)) },
                                        modifier = Modifier.testTag("topbar_gocharting_button")
                                    ) {
                                        Icon(Icons.Rounded.CandlestickChart, contentDescription = "GoCharting OSS Chart")
                                    }
                                    IconButton(
                                        onClick = { navController.navigate(LipiScriptRoute(activeSymbol)) },
                                        modifier = Modifier.testTag("topbar_lipi_studio_button")
                                    ) {
                                        Icon(Icons.Rounded.Code, contentDescription = "Lipi Script & Indicators")
                                    }
                                }
                                IconButton(
                                    onClick = onToggleTheme,
                                    modifier = Modifier.testTag("toggle_theme_button")
                                ) {
                                    Icon(
                                        imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                        contentDescription = "Toggle Dark/Light Theme"
                                    )
                                }
                                IconButton(
                                    onClick = { navController.navigate(FeedSettingsRoute) },
                                    modifier = Modifier.testTag("topbar_feed_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = "Feed & Simulation Settings"
                                    )
                                }
                                if (!useRail) {
                                    IconButton(
                                        onClick = { showTopOverflowSheet = true },
                                        modifier = Modifier.testTag("topbar_more_tools_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = "More Trading Tools"
                                        )
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            )
                        )
                        MarketSentimentDashboardBar(
                            sentiment = marketSentiment,
                            isRefreshing = isRefreshingSentiment,
                            onClick = { showSentimentDialog = true }
                        )
                    }
                }
            },
            bottomBar = {
                // Hide bottom tab bar while soft keyboard or order modal is active so thumb taps
                // near the number row can never accidentally switch to Watchlist or Journal.
                if (showTopLevelChrome && !useRail && !isImeVisible && !guardState.isOrderModalOpen) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        destinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true
                            val badgeCount = when (dest.route) {
                                SignalsRoute -> badges.activeSignalsCount
                                PositionsRoute -> badges.openPositionsCount
                                OrdersRoute -> badges.pendingOrdersCount
                                SetupsRoute -> badges.openSetupsCount
                                else -> 0
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route, false) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (badgeCount > 0) {
                                                Badge { Text(badgeCount.toString()) }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label
                                        )
                                    }
                                },
                                label = {
                                    Text(
                                        text = dest.label,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelChrome && useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        destinations.forEach { dest ->
                            val selected = currentDestination?.hasRoute(dest.route::class) == true
                            val badgeCount = when (dest.route) {
                                SignalsRoute -> badges.activeSignalsCount
                                PositionsRoute -> badges.openPositionsCount
                                OrdersRoute -> badges.pendingOrdersCount
                                SetupsRoute -> badges.openSetupsCount
                                else -> 0
                            }
                            NavigationRailItem(
                                selected = selected,
                                enabled = !guardState.isNavigationLocked,
                                onClick = { navigateTopLevel(dest.route, false) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (badgeCount > 0) {
                                                Badge { Text(badgeCount.toString()) }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label
                                        )
                                    }
                                },
                                label = { Text(dest.label) }
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = WatchlistRoute,
                    modifier = Modifier.weight(1f).fillMaxSize()
                ) {
                    composable<WatchlistRoute> {
                        WatchlistScreen(
                            onInstrumentClick = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                val hasChain = com.example.domain.options.OptionChainEligibility.hasOptionChain(symbol)
                                navController.navigate(
                                    ChartRoute(
                                        symbol = symbol,
                                        timeframe = com.example.domain.signal.Timeframe.M5.name,
                                        analyticalMode = true,
                                        showOptionChainModal = hasChain
                                    )
                                )
                            },
                            onOpenOrderTicket = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onQuickTrade = { symbol, side ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(
                                    InstrumentDetailRoute(
                                        symbol = symbol,
                                        prefillSide = side?.name
                                    )
                                )
                            },
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            },
                            onOpenOptionChain = { underlying ->
                                navController.navigate(OptionChainRoute(underlying))
                            },
                            onOpenNews = {
                                navController.navigate(NewsRoute)
                            },
                            onOpenMarketPulse = { initialTab ->
                                if (initialTab == 1) {
                                    navigateTopLevel(HeatmapsRoute, false)
                                } else {
                                    navController.navigate(MarketPulseRoute(initialTab = initialTab))
                                }
                            },
                            onOpenStrategyCoaches = {
                                navController.navigate(StrategyCoachesRoute)
                            },
                            onOpenChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(
                                    ChartRoute(
                                        symbol = symbol,
                                        timeframe = com.example.domain.signal.Timeframe.M5.name,
                                        analyticalMode = true,
                                        showOptionChainModal = false
                                    )
                                )
                            },
                            onOpenMultiChart = { workspaceId ->
                                navController.navigate(MultiChartRoute(workspaceId = workspaceId))
                            },
                            onOpenGoCharting = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(GoChartingRoute(symbol))
                            },
                            onOpenLipiStudio = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(LipiScriptRoute(symbol))
                            },
                            onOpenGlobalInstrument = { globalSymbol ->
                                navController.navigate(GlobalInstrumentDetailRoute(globalSymbol))
                            },
                            onOpenQuantDesk = {
                                navController.navigate(QuantDeskRoute(initialTab = 0, symbol = activeSymbol))
                            }
                        )
                    }
                    composable<MultiChartRoute> {
                        MultiChartScreen(
                            onBack = { navController.popBackStack() },
                            onOpenSingleChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            }
                        )
                    }
                    composable<StrategyWorkbenchRoute> {
                        StrategyWorkbenchScreen(
                            onBack = { navController.popBackStack() },
                            onOpenTicket = { symbol, side, quantity ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(
                                    InstrumentDetailRoute(
                                        symbol = symbol,
                                        prefillSide = side,
                                        // The rebalancer deals in delivery stock; the scanner
                                        // sends no quantity and leaves the product alone.
                                        prefillProduct = if (quantity > 0) "CARRY_FORWARD" else null,
                                        prefillQuantity = quantity.takeIf { it > 0 }?.toString()
                                    )
                                )
                            },
                            onSendPlannedOrder = { symbol, entry, stop, target, quantity ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(
                                    InstrumentDetailRoute(
                                        symbol = symbol,
                                        prefillSide = OrderSide.BUY.name,
                                        prefillEntry = entry,
                                        prefillSl = stop,
                                        prefillTarget = target,
                                        prefillProduct = "INTRADAY",
                                        prefillQuantity = quantity.takeIf { it > 0 }?.toString()
                                    )
                                )
                            }
                        )
                    }
                    composable<StudyHubRoute> { entry ->
                        StudyHubScreen(
                            initialTab = entry.toRoute<StudyHubRoute>().initialTab,
                            onBack = { navController.popBackStack() },
                            onOpenChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            }
                        )
                    }
                    composable<StrategyCoachesRoute> {
                        AiStrategyCoachesScreen(
                            onBack = { navController.popBackStack() },
                            onOpenAiSettings = {
                                navController.navigate(FeedSettingsRoute)
                            }
                        )
                    }
                    composable<HeatmapsRoute> {
                        HeatmapsScreen(
                            onOpenInstrument = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onOpenChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            }
                        )
                    }
                    composable<MarketPulseRoute> {
                        MarketPulseScreen(
                            onBack = { navController.popBackStack() },
                            onOpenInstrument = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onOpenChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            },
                            onOpenGlobalInstrument = { globalSymbol ->
                                navController.navigate(GlobalInstrumentDetailRoute(globalSymbol))
                            }
                        )
                    }
                    composable<ResearchScreenerRoute> {
                        ResearchScreenerScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<GlobalInstrumentDetailRoute> {
                        GlobalInstrumentDetailScreen(
                            onBack = { navController.popBackStack() },
                            onOpenAllGlobalMarkets = {
                                navController.navigate(MarketPulseRoute(initialTab = 3))
                            },
                            onOpenLocalInstrument = { localSymbol ->
                                shellViewModel.setActiveSymbol(localSymbol)
                                navController.navigate(InstrumentDetailRoute(localSymbol))
                            },
                            onOpenLocalFullChart = { localSymbol ->
                                shellViewModel.setActiveSymbol(localSymbol)
                                navController.navigate(ChartRoute(localSymbol))
                            },
                            onOpenOptionChain = { underlying ->
                                navController.navigate(OptionChainRoute(underlying))
                            }
                        )
                    }
                    composable<QuantDeskRoute> {
                        QuantDeskScreen(
                            onBack = { navController.popBackStack() },
                            onSendToOrderTicket = { route ->
                                shellViewModel.setActiveSymbol(route.symbol)
                                navController.navigate(route)
                            },
                            onOpenSpreadChart = { symA, symB ->
                                navController.navigate(SpreadChartRoute(symbolA = symA, symbolB = symB))
                            },
                            onOpenChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            }
                        )
                    }
                    composable<ToolHubRoute> { entry ->
                        val args = entry.toRoute<ToolHubRoute>()
                        ToolHubScreen(
                            initialCategoryName = args.initialCategory,
                            onBack = { navController.popBackStack() },
                            onNavigate = { destination ->
                                when (destination) {
                                    ToolDestination.Watchlist -> navigateTopLevel(WatchlistRoute, true)
                                    ToolDestination.Heatmaps -> navigateTopLevel(HeatmapsRoute, false)
                                    ToolDestination.Signals -> navigateTopLevel(SignalsRoute, false)
                                    ToolDestination.Positions -> navigateTopLevel(PositionsRoute, false)
                                    ToolDestination.Orders -> navigateTopLevel(OrdersRoute, false)
                                    ToolDestination.Journal -> navigateTopLevel(JournalRoute, false)
                                    ToolDestination.FeedSettings -> navController.navigate(FeedSettingsRoute)
                                    ToolDestination.News -> navController.navigate(NewsRoute)
                                    ToolDestination.EconomicCalendar -> navController.navigate(EconomicCalendarRoute)
                                    ToolDestination.Setups -> navigateTopLevel(SetupsRoute, false)
                                    ToolDestination.StrategyWorkbench -> navController.navigate(StrategyWorkbenchRoute)
                                    ToolDestination.StrategyCoaches -> navController.navigate(StrategyCoachesRoute)
                                    ToolDestination.MultiChart -> navController.navigate(MultiChartRoute())
                                    ToolDestination.GoCharting -> navController.navigate(GoChartingRoute(activeSymbol))
                                    ToolDestination.LipiScript -> navController.navigate(LipiScriptRoute(activeSymbol))
                                    ToolDestination.DualScalp -> navController.navigate(DualScalpChartRoute(activeSymbol))
                                    ToolDestination.ChartActive -> navController.navigate(ChartRoute(activeSymbol))
                                    ToolDestination.SpreadChart -> navController.navigate(SpreadChartRoute())
                                    is ToolDestination.OptionChain -> navController.navigate(
                                        OptionChainRoute(destination.underlying, destination.initialTab)
                                    )
                                    is ToolDestination.MarketPulse -> navController.navigate(
                                        MarketPulseRoute(destination.initialTab)
                                    )
                                    is ToolDestination.QuantDesk -> navController.navigate(
                                        QuantDeskRoute(initialTab = destination.initialTab, symbol = activeSymbol)
                                    )
                                    is ToolDestination.StudyHub -> navController.navigate(
                                        StudyHubRoute(destination.initialTab)
                                    )
                                    is ToolDestination.NseEodDesk -> navController.navigate(
                                        NseEodDeskRoute(destination.initialTab)
                                    )
                                    ToolDestination.BrokerRouter -> navController.navigate(BrokerRouterRoute)
                                    ToolDestination.OptionsClub -> navController.navigate(OptionsClubRoute)
                                }
                            }
                        )
                    }
                    composable<NseEodDeskRoute> { entry ->
                        val args = entry.toRoute<NseEodDeskRoute>()
                        NseEodDeskScreen(
                            initialTab = args.initialTab,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<BrokerRouterRoute> {
                        BrokerRouterScreen(onBack = { navController.popBackStack() })
                    }
                    composable<OptionsClubRoute> {
                        OptionsClubScreen(
                            onBack = { navController.popBackStack() },
                            onOpenDestination = { dest ->
                                when (dest) {
                                    ToolDestination.ChartActive -> navController.navigate(ChartRoute(activeSymbol))
                                    ToolDestination.BrokerRouter -> navController.navigate(BrokerRouterRoute)
                                    is ToolDestination.OptionChain -> navController.navigate(OptionChainRoute(dest.underlying, dest.initialTab))
                                    is ToolDestination.NseEodDesk -> navController.navigate(NseEodDeskRoute(dest.initialTab))
                                    else -> navController.navigate(ToolHubRoute())
                                }
                            }
                        )
                    }
                    composable<NewsRoute> {
                        MarketNewsScreen(
                            onBack = { navController.popBackStack() },
                            onOpenSymbol = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onOpenEconomicCalendar = {
                                navController.navigate(EconomicCalendarRoute)
                            }
                        )
                    }
                    composable<EconomicCalendarRoute> {
                        EconomicCalendarScreen(onBack = { navController.popBackStack() })
                    }
                    composable<OptionChainRoute> {
                        OptionChainScreen(
                            onBack = { navController.popBackStack() },
                            onOpenInstrumentDetail = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onSendLegToOrderTicket = { route ->
                                shellViewModel.setActiveSymbol(route.symbol)
                                navController.navigate(route)
                            },
                            onOpenDualScalpChart = { underlying ->
                                navController.navigate(DualScalpChartRoute(underlying))
                            },
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            }
                        )
                    }
                    composable<SignalsRoute> {
                        SignalsScreen(
                            onCreateOrderFromSignal = { route ->
                                shellViewModel.setActiveSymbol(route.symbol)
                                navController.navigate(route)
                            },
                            onOpenChart = { symbol, timeframe ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol, timeframe))
                            },
                            onOpenOptionChain = { underlying, tab ->
                                navController.navigate(OptionChainRoute(underlying, tab))
                            },
                            onOpenDualScalp = { underlying ->
                                navController.navigate(DualScalpChartRoute(underlying))
                            },
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            },
                            onOpenResearchScreener = {
                                navController.navigate(ResearchScreenerRoute)
                            },
                            onShowMessage = { msg ->
                                coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                            requestedTab = pendingSignalsTabKey?.let { key ->
                                com.example.ui.screens.signals.SignalsTab.entries.find { it.name == key }
                            },
                            onRequestedTabConsumed = { pendingSignalsTabKey = null }
                        )
                    }
                    composable<InstrumentDetailRoute> {
                        InstrumentDetailScreen(
                            onBack = { navController.popBackStack() },
                            onOrderPlacedNavigate = { message, goToOrdersTab ->
                                navController.popBackStack()
                                navigateTopLevel(if (goToOrdersTab) OrdersRoute else PositionsRoute, true)
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(message)
                                }
                            },
                            onOpenOptionChain = { underlying ->
                                navController.navigate(OptionChainRoute(underlying))
                            },
                            onOpenChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            },
                            onOpenSpreadChart = { symbol ->
                                val counterpart = if (symbol.equals("NIFTY", ignoreCase = true)) "BANKNIFTY" else "NIFTY"
                                navController.navigate(SpreadChartRoute(symbolA = symbol, symbolB = counterpart))
                            },
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            }
                        )
                    }
                    composable<ChartRoute> {
                        ChartScreen(
                            onBack = { navController.popBackStack() },
                            onTrade = { route ->
                                shellViewModel.setActiveSymbol(route.symbol)
                                navController.navigate(route)
                            },
                            onOpenOptionChain = { underlying ->
                                navController.navigate(OptionChainRoute(underlying))
                            },
                            onOpenOptionContractChart = { contractSymbol ->
                                shellViewModel.setActiveSymbol(contractSymbol)
                                navController.navigate(
                                    ChartRoute(
                                        symbol = contractSymbol,
                                        timeframe = com.example.domain.signal.Timeframe.M5.name,
                                        analyticalMode = true,
                                        showOptionChainModal = false
                                    )
                                )
                            },
                            onOpenSpreadChart = { symbol ->
                                val counterpart = if (symbol.equals("NIFTY", ignoreCase = true)) "BANKNIFTY" else "NIFTY"
                                navController.navigate(SpreadChartRoute(symbolA = symbol, symbolB = counterpart))
                            },
                            onOpenDualScalpChart = { symbol ->
                                navController.navigate(DualScalpChartRoute(symbol))
                            },
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            }
                        )
                    }
                    composable<DualScalpChartRoute> {
                        DualScalpChartScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<SpreadChartRoute> {
                        SpreadChartScreen(
                            onBack = { navController.popBackStack() },
                            onSendLegToOrderTicket = { route ->
                                shellViewModel.setActiveSymbol(route.symbol)
                                navController.navigate(route)
                            }
                        )
                    }
                    composable<GoChartingRoute> {
                        GoChartingScreen(
                            onBack = { navController.popBackStack() },
                            onOpenLightweightChart = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol))
                            },
                            onOpenLipiStudio = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(LipiScriptRoute(symbol))
                            },
                            onOpenOptionChain = { underlying ->
                                navController.navigate(OptionChainRoute(underlying))
                            }
                        )
                    }
                    composable<LipiScriptRoute> {
                        LipiScriptStudioScreen(
                            onBack = { navController.popBackStack() },
                            onOpenGoCharting = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(GoChartingRoute(symbol))
                            }
                        )
                    }
                    composable<PositionsRoute> {
                        PositionsScreen(
                            onOpenDetail = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            }
                        )
                    }
                    composable<OrdersRoute> {
                        OrdersScreen()
                    }
                    composable<SetupsRoute> {
                        SetupsScreen(
                            onOpenInstrument = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            },
                            onOpenOptionChain = { underlying ->
                                navController.navigate(OptionChainRoute(underlying))
                            },
                            onOpenChart = { symbol, timeframe ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(ChartRoute(symbol, timeframe))
                            },
                            onCreateOrderFromSetup = { route ->
                                shellViewModel.setActiveSymbol(route.symbol)
                                navController.navigate(route)
                            }
                        )
                    }
                    composable<JournalRoute> {
                        JournalScreen(
                            onOpenFeedSettings = {
                                navController.navigate(FeedSettingsRoute)
                            },
                            onOpenInstrument = { symbol ->
                                shellViewModel.setActiveSymbol(symbol)
                                navController.navigate(InstrumentDetailRoute(symbol))
                            }
                        )
                    }
                    composable<FeedSettingsRoute> {
                        FeedSettingsScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }

        if (showVoiceModal) {
            val modalInstruments by shellViewModel.instruments.collectAsStateWithLifecycle()
            VoiceOrderBottomSheet(
                instruments = modalInstruments,
                activeSymbol = activeSymbol,
                executionFeedback = voiceOrderFeedback,
                onConfirmOrder = { parsedOrder ->
                    shellViewModel.placeVoiceOrder(parsedOrder)
                },
                onOpenInOrderTicket = { parsedOrder ->
                    shellViewModel.setActiveSymbol(parsedOrder.instrument.symbol)
                    shellViewModel.resetVoiceOrderFeedback()
                    showVoiceModal = false
                    navController.navigate(
                        InstrumentDetailRoute(
                            symbol = parsedOrder.instrument.symbol,
                            prefillSide = parsedOrder.side.name,
                            prefillEntry = parsedOrder.limitPrice?.toPlainString(),
                            prefillSl = parsedOrder.stopLossPrice?.toPlainString(),
                            prefillTarget = parsedOrder.targetPrice?.toPlainString(),
                            prefillProduct = parsedOrder.productType.name
                        )
                    )
                },
                onResetFeedback = { shellViewModel.resetVoiceOrderFeedback() },
                onDismiss = {
                    showVoiceModal = false
                    shellViewModel.resetVoiceOrderFeedback()
                }
            )
        }

        if (showHotkeysDialog) {
            KeyboardHotkeysDialog(
                activeSymbol = activeSymbol,
                onDismiss = { showHotkeysDialog = false }
            )
        }

        if (showSentimentDialog) {
            MarketSentimentDetailDialog(
                sentiment = marketSentiment,
                isRefreshing = isRefreshingSentiment,
                lastSyncLabel = sentimentSyncLabel,
                onRefresh = { shellViewModel.refreshMarketSentiment() },
                onOpenScreener = { navController.navigate(MarketPulseRoute(initialTab = 4)) },
                onDismiss = { showSentimentDialog = false }
            )
        }

        if (showTopOverflowSheet) {
            CategorizedToolsOverflowSheet(
                activeSymbol = activeSymbol,
                cloudUserEmail = cloudSyncSummary.user?.email,
                onDismiss = { showTopOverflowSheet = false },
                onOpenToolHub = {
                    showTopOverflowSheet = false
                    navController.navigate(ToolHubRoute())
                },
                onOpenZonex = {
                    showTopOverflowSheet = false
                    pendingSignalsTabKey = com.example.ui.screens.signals.SignalsTab.ZONEX.name
                    navigateTopLevel(SignalsRoute, false)
                },
                onOpenLionStocks = {
                    showTopOverflowSheet = false
                    pendingSignalsTabKey = com.example.ui.screens.signals.SignalsTab.LION_STOCKS.name
                    navigateTopLevel(SignalsRoute, false)
                },
                onOpenSwingSetups = {
                    showTopOverflowSheet = false
                    pendingSignalsTabKey = com.example.ui.screens.signals.SignalsTab.SWING_SCANNERS.name
                    navigateTopLevel(SignalsRoute, false)
                },
                onOpenDualScalp = {
                    showTopOverflowSheet = false
                    navController.navigate(DualScalpChartRoute(activeSymbol))
                },
                onOpenGoCharting = {
                    showTopOverflowSheet = false
                    navController.navigate(GoChartingRoute(activeSymbol))
                },
                onOpenLipiScript = {
                    showTopOverflowSheet = false
                    navController.navigate(LipiScriptRoute(activeSymbol))
                },
                onOpenMultiChart = {
                    showTopOverflowSheet = false
                    navController.navigate(MultiChartRoute())
                },
                onOpenHeatmaps = {
                    showTopOverflowSheet = false
                    navigateTopLevel(HeatmapsRoute, false)
                },
                onOpenDataDash = {
                    showTopOverflowSheet = false
                    navigateTopLevel(SetupsRoute, false)
                },
                onOpenOptionChain = {
                    showTopOverflowSheet = false
                    navController.navigate(OptionChainRoute("NIFTY"))
                },
                onOpenMarketPulse = {
                    showTopOverflowSheet = false
                    navController.navigate(MarketPulseRoute(initialTab = 0))
                },
                onOpenResearchScreener = {
                    showTopOverflowSheet = false
                    navController.navigate(ResearchScreenerRoute)
                },
                onOpenQuantDesk = {
                    showTopOverflowSheet = false
                    navController.navigate(QuantDeskRoute(initialTab = 0, symbol = activeSymbol))
                },
                onOpenStrategyWorkbench = {
                    showTopOverflowSheet = false
                    navController.navigate(StrategyWorkbenchRoute)
                },
                onOpenCoaches = {
                    showTopOverflowSheet = false
                    navController.navigate(StrategyCoachesRoute)
                },
                onOpenStudyHub = {
                    showTopOverflowSheet = false
                    navController.navigate(StudyHubRoute())
                },
                onOpenHotkeys = {
                    showTopOverflowSheet = false
                    showHotkeysDialog = true
                },
                onOpenCloudSync = {
                    showTopOverflowSheet = false
                    showCloudSyncSheet = true
                }
            )
        }

        if (showCloudSyncSheet) {
            com.example.ui.screens.settings.CloudSyncBottomSheet(
                summary = cloudSyncSummary,
                authBusy = cloudAuthBusy,
                onDismiss = { showCloudSyncSheet = false },
                onSignIn = { ctx -> shellViewModel.signInCloudWithGoogle(ctx) },
                onSwitchGoogleAccount = { ctx -> shellViewModel.switchCloudGoogleAccount(ctx) },
                onSignOut = { shellViewModel.signOutCloud() },
                onBackupNow = { name -> shellViewModel.backupToCloud(name) },
                onRestoreNow = { shellViewModel.restoreFromCloud() },
                onActivateProfile = { profile -> shellViewModel.activateCloudProfile(profile) },
                onToggleAutoSync = { enabled -> shellViewModel.setAutoCloudSyncEnabled(enabled) }
            )
        }

        if (showGlobalSearchSheet) {
            val searchInstruments by shellViewModel.instruments.collectAsStateWithLifecycle()
            GlobalSearchSheet(
                instruments = searchInstruments,
                onDismiss = { showGlobalSearchSheet = false },
                onOpenChart = { sym ->
                    shellViewModel.setActiveSymbol(sym)
                    navController.navigate(ChartRoute(sym))
                },
                onOpenOrderTicket = { sym ->
                    shellViewModel.setActiveSymbol(sym)
                    navController.navigate(InstrumentDetailRoute(sym))
                },
                onSelectIndicator = { _ ->
                    navController.navigate(ChartRoute(activeSymbol))
                },
                onSelectTool = { toolId ->
                    when (toolId) {
                        GlobalAppToolId.DUAL_SCALP -> navController.navigate(DualScalpChartRoute(activeSymbol))
                        GlobalAppToolId.OPTION_CHAIN -> navController.navigate(OptionChainRoute("NIFTY"))
                        GlobalAppToolId.STRATEGY_WORKBENCH -> navController.navigate(StrategyWorkbenchRoute)
                        GlobalAppToolId.QUANT_DESK -> navController.navigate(QuantDeskRoute(initialTab = 0, symbol = activeSymbol))
                        GlobalAppToolId.SIGNALS -> navigateTopLevel(SignalsRoute, false)
                        GlobalAppToolId.JOURNAL -> navigateTopLevel(JournalRoute, false)
                        GlobalAppToolId.HEATMAPS -> navigateTopLevel(HeatmapsRoute, false)
                        GlobalAppToolId.DATA_DASH -> navigateTopLevel(SetupsRoute, false)
                        GlobalAppToolId.LIPI_STUDIO -> navController.navigate(LipiScriptRoute(activeSymbol))
                        GlobalAppToolId.MULTI_CHART -> navController.navigate(MultiChartRoute())
                        GlobalAppToolId.STUDY_HUB -> navController.navigate(StudyHubRoute())
                        GlobalAppToolId.AI_COACHES -> navController.navigate(StrategyCoachesRoute)
                        GlobalAppToolId.MARKET_PULSE -> navController.navigate(MarketPulseRoute(initialTab = 0))
                        GlobalAppToolId.FEED_SETTINGS -> navController.navigate(FeedSettingsRoute)
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategorizedToolsOverflowSheet(
    activeSymbol: String,
    cloudUserEmail: String?,
    onDismiss: () -> Unit,
    onOpenToolHub: () -> Unit,
    onOpenZonex: () -> Unit,
    onOpenLionStocks: () -> Unit,
    onOpenSwingSetups: () -> Unit,
    onOpenDualScalp: () -> Unit,
    onOpenGoCharting: () -> Unit,
    onOpenLipiScript: () -> Unit,
    onOpenMultiChart: () -> Unit,
    onOpenHeatmaps: () -> Unit,
    onOpenDataDash: () -> Unit,
    onOpenOptionChain: () -> Unit,
    onOpenMarketPulse: () -> Unit,
    onOpenResearchScreener: () -> Unit,
    onOpenQuantDesk: () -> Unit,
    onOpenStrategyWorkbench: () -> Unit,
    onOpenCoaches: () -> Unit,
    onOpenStudyHub: () -> Unit,
    onOpenHotkeys: () -> Unit,
    onOpenCloudSync: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("topbar_overflow_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Trading Desk & Tools",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            OverflowToolRow(
                title = "All Tools Hub (Style Filter)",
                subtitle = "Quantsapp-style catalog • Intraday, Options, Expiry & Hedging",
                icon = Icons.Rounded.Apps,
                onClick = onOpenToolHub,
                testTag = "menu_tool_hub"
            )
            OverflowToolRow(
                title = "Zonex Multi-Asset Scanners",
                subtitle = "77 scanners · Entry/SL/T1–T3 · NSE, BSE, F&O, MCX, Crypto & FX",
                icon = Icons.Rounded.AutoGraph,
                onClick = onOpenZonex,
                testTag = "menu_zonex"
            )
            OverflowToolRow(
                title = "Lion Stocks Screener (Read-Only)",
                subtitle = "AMFI cap-tier fundamentals, dividends, VCP & thesis tracker",
                icon = Icons.Rounded.FilterList,
                onClick = onOpenLionStocks,
                testTag = "menu_lion_stocks"
            )
            OverflowToolRow(
                title = "Swing Setups Screener (Read-Only)",
                subtitle = "11 swing scanners, RS rating, Darvas, VCP, sector rotation & journal",
                icon = Icons.Rounded.Insights,
                onClick = onOpenSwingSetups,
                testTag = "menu_swing_setups"
            )

            OverflowCategoryHeader("Charts & Execution")
            OverflowToolRow(
                title = "Dual Spot + Option Scalp",
                subtitle = "Synced 2-chart scalper for $activeSymbol + replay & 1-tap exit",
                icon = Icons.Rounded.Splitscreen,
                onClick = onOpenDualScalp,
                testTag = "menu_dual_scalp_chart"
            )
            OverflowToolRow(
                title = "GoCharting OSS Chart",
                subtitle = "Full web charting with custom drawing tools",
                icon = Icons.Rounded.CandlestickChart,
                onClick = onOpenGoCharting
            )
            OverflowToolRow(
                title = "Lipi Script & 32+ Indicators",
                subtitle = "Script editor & advanced indicator studio",
                icon = Icons.Rounded.Code,
                onClick = onOpenLipiScript
            )
            OverflowToolRow(
                title = "Multi-Chart (2×2)",
                subtitle = "4-pane synchronized market monitor",
                icon = Icons.AutoMirrored.Rounded.ViewQuilt,
                onClick = onOpenMultiChart
            )

            HorizontalDivider()
            OverflowCategoryHeader("Market Breadth & Options")
            OverflowToolRow(
                title = "Market Heatmaps",
                subtitle = "Sector breadth & intraday gainers/losers map",
                icon = Icons.Filled.GridView,
                onClick = onOpenHeatmaps,
                testTag = "menu_heatmaps"
            )
            OverflowToolRow(
                title = "F&O Data Dash (Direct)",
                subtitle = "Live PCR, OI change, max pain & sniper setups",
                icon = Icons.Filled.Bolt,
                onClick = onOpenDataDash,
                testTag = "menu_data_dash"
            )
            OverflowToolRow(
                title = "Options, Basket & Scalper Pro",
                subtitle = "Option chain strikes, payoff builder & basket legs",
                icon = Icons.Rounded.GridOn,
                onClick = onOpenOptionChain
            )
            OverflowToolRow(
                title = "Market Pulse",
                subtitle = "Global indices, FII/DII institutional flow & breadth",
                icon = Icons.Rounded.Insights,
                onClick = onOpenMarketPulse
            )
            OverflowToolRow(
                title = "Screener (Research Only)",
                subtitle = "AMFI cap-tier fundamentals, safe/strict dividend presets & CSV import",
                icon = Icons.Rounded.FilterList,
                onClick = onOpenResearchScreener,
                testTag = "menu_research_screener"
            )

            HorizontalDivider()
            OverflowCategoryHeader("Quant, AI & Study")
            OverflowToolRow(
                title = "Quant, Growthvista & Ratio Desk",
                subtitle = "Pair ratios, factor screens & divergence models",
                icon = Icons.Rounded.AutoGraph,
                onClick = onOpenQuantDesk
            )
            OverflowToolRow(
                title = "Strategy Workbench",
                subtitle = "Custom rule builder & OTE Fibonacci tuning",
                icon = Icons.Rounded.Science,
                onClick = onOpenStrategyWorkbench
            )
            OverflowToolRow(
                title = "AI Strategy Coaches",
                subtitle = "Multi-persona Gemini coaching & portfolio audit",
                icon = Icons.Rounded.Psychology,
                onClick = onOpenCoaches
            )
            OverflowToolRow(
                title = "Calculators, zone scan & lessons",
                subtitle = "2.6 range, pivot, position sizer & strategy modules",
                icon = Icons.Rounded.School,
                onClick = onOpenStudyHub,
                testTag = "menu_study_hub"
            )
            OverflowToolRow(
                title = "Keyboard Shortcuts",
                subtitle = "Hardware keyboard bindings for fast execution",
                icon = Icons.Rounded.Keyboard,
                onClick = onOpenHotkeys
            )

            HorizontalDivider()
            OverflowCategoryHeader("Cloud Backup & Account")
            OverflowToolRow(
                title = "Cloud Sync & Strategy Profiles",
                subtitle = cloudUserEmail?.let { "Signed in as $it" } ?: "Sign in with Google to sync journal & presets",
                icon = Icons.Rounded.CloudDone,
                onClick = onOpenCloudSync,
                testTag = "menu_cloud_sync"
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun OverflowCategoryHeader(title: String) {
    Text(
        text = title.uppercase(java.util.Locale.US),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun OverflowToolRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String? = null
) {
    val rowMod = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clickable(onClick = onClick)
        .let { if (testTag != null) it.testTag(testTag) else it }

    Surface(
        modifier = rowMod,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Requests POST_NOTIFICATIONS once per process, on first composition.
 *
 * Deliberately fire-and-forget: the result is not stored and nothing is gated on it. If the user
 * declines, the app carries on exactly as before — [com.example.data.notifications.TradeNotificationManager]
 * already checks the permission before every post, and the Signals screen still offers the toggle
 * that re-asks. Nagging on every launch is how an app gets its notifications turned off in system
 * settings, which is the one state that cannot be recovered from in-app.
 *
 * Below Android 13 there is no runtime permission to request and this does nothing.
 */
@Composable
private fun RequestNotificationPermissionOnce() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Nothing to do either way; the manager re-checks before it posts. */ }

    LaunchedEffect(Unit) {
        // Wait for MainActivity's initial frame and SurfaceSyncGroup window sync to finish
        // before launching the Android 13+ system permission dialog.
        delay(900L)
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        // Only asked when not already held. The system itself stops showing the dialog after the
        // user has declined twice, so this cannot become a loop.
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
