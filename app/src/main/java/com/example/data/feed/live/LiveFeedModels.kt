package com.example.data.feed.live

import com.example.domain.depth.DepthCapability
import com.example.domain.model.MarketSegment

enum class FeedType(
    val label: String,
    val description: String,
    val coveredSegments: Set<MarketSegment>,
    val defaultDepthCapability: DepthCapability = DepthCapability.NONE,
    val isDelayedByDefault: Boolean = false
) {
    SIMULATED(
        label = "Simulated Feed",
        description = "Built-in 1s offline GBM simulator (Default)",
        coveredSegments = setOf(
            MarketSegment.NSE,
            MarketSegment.BSE,
            MarketSegment.CRYPTO,
            MarketSegment.MCX,
            MarketSegment.US_STOCK,
            MarketSegment.FOREX
        ),
        defaultDepthCapability = DepthCapability.NONE
    ),
    BINANCE_LIVE(
        label = "Binance Live",
        description = "Public WebSocket trade + L2 depth20@100ms stream (Crypto — no API key)",
        coveredSegments = setOf(MarketSegment.CRYPTO),
        defaultDepthCapability = DepthCapability.L2
    ),
    ANGEL_ONE_LIVE(
        label = "Angel One SmartAPI",
        description = "Authenticated SmartStream WS LTP mode (NSE, BSE, MCX — L1 only)",
        coveredSegments = setOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    UPSTOX_LIVE(
        label = "Upstox V3 Live",
        description = "Authenticated Market Data Feed V3 (Protobuf — L1 LTP)",
        coveredSegments = setOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    KITE_STUB(
        label = "Zerodha KiteTicker",
        description = "Authenticated KiteTicker Binary WS (NSE, BSE, MCX — L1 LTP)",
        coveredSegments = setOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    US_STOCKS_LIVE(
        label = "US Stocks (CBOE / Delayed Public)",
        description = "CBOE WS when configured; otherwise honest delayed public US equity quotes",
        coveredSegments = setOf(MarketSegment.US_STOCK),
        defaultDepthCapability = DepthCapability.NONE,
        isDelayedByDefault = true
    ),
    FOREX_LIVE(
        label = "Forex (FX / Delayed Public)",
        description = "FX WS when configured; otherwise honest delayed public FX quotes",
        coveredSegments = setOf(MarketSegment.FOREX),
        defaultDepthCapability = DepthCapability.NONE,
        isDelayedByDefault = true
    ),
    CRYPTO_FO_LIVE(
        label = "Crypto F&O Multi-WS",
        description = "Unified Binance Spot/USD-M + Bybit V5 + Deribit Options/Perps WS (no key)",
        coveredSegments = setOf(MarketSegment.CRYPTO),
        defaultDepthCapability = DepthCapability.L2
    ),
    MCX_MULTI_WS(
        label = "MCX Commodities Multi-WS",
        description = "Angel One SmartStream MCX WS + 24/7 PAXG/COMEX INR parity bridge",
        coveredSegments = setOf(MarketSegment.MCX),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    DHAN_LIVE(
        label = "DhanHQ Market Feed v2",
        description = "Authenticated Binary WS v2 (NSE, BSE, MCX — local Newton-Raphson IV solver)",
        coveredSegments = setOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    SHOONYA_LIVE(
        label = "Shoonya (Finvasia)",
        description = "Authenticated NorenWSTP WS (NSE, BSE, MCX — zero-brokerage touchline feed)",
        coveredSegments = setOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    DERIBIT_LIVE(
        label = "Deribit Options & Perps WS",
        description = "Public JSON-RPC v2 WS (BTC/ETH perpetuals, options Mark IV & OI — no key required)",
        coveredSegments = setOf(MarketSegment.CRYPTO),
        defaultDepthCapability = DepthCapability.L2
    ),
    DELTA_EXCHANGE_LIVE(
        label = "Delta Exchange Crypto F&O",
        description = "India/Global v2/ticker WS (BTC/ETH/SOL options & perpetuals — public or keyed)",
        coveredSegments = setOf(MarketSegment.CRYPTO),
        defaultDepthCapability = DepthCapability.L1_ONLY
    ),
    BREEZE_LIVE(
        label = "ICICI Breeze Live",
        description = "Authenticated Breeze LiveStream WS (NSE, BSE — options & equity ticks)",
        coveredSegments = setOf(MarketSegment.NSE, MarketSegment.BSE),
        defaultDepthCapability = DepthCapability.L1_ONLY
    );

    fun supportsSegment(segment: MarketSegment): Boolean = segment in coveredSegments
}

enum class LiveConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

typealias FeedConnectionStatus = LiveConnectionStatus

enum class SegmentBadgeMode(val label: String) {
    LIVE("LIVE"),
    DELAYED("DELAYED"),
    SIMULATED("SIMULATED"),
    SUSPENDED("FEED LOST")
}

data class SegmentFeedConfig(
    val segment: MarketSegment,
    val feedType: FeedType,
    val isEnabled: Boolean = true
)

data class SegmentFeedStatus(
    val segment: MarketSegment,
    val badge: SegmentBadgeMode,
    val lastTickMillis: Long? = null,
    val detail: String = "",
    val activeFeedType: FeedType = FeedType.SIMULATED,
    val connectionStatus: LiveConnectionStatus = LiveConnectionStatus.DISCONNECTED,
    val isEnabled: Boolean = true,
    val depthCapability: DepthCapability = DepthCapability.NONE
)

data class BrokerFeedSettings(
    val selectedFeed: FeedType = FeedType.SIMULATED,
    val segmentConfigs: Map<MarketSegment, SegmentFeedConfig> = defaultSegmentConfigs(),
    val angelOneApiKey: String = "",
    val angelOneClientCode: String = "",
    val angelOnePin: String = "",
    val angelOneTotpSecret: String = "",
    val upstoxApiKey: String = "",
    val upstoxAccessToken: String = "",
    val kiteApiKey: String = "",
    val kiteAccessToken: String = "",
    val dhanClientId: String = "",
    val dhanAccessToken: String = "",
    val shoonyaUserId: String = "",
    val shoonyaVendorCode: String = "",
    val shoonyaApiKey: String = "",
    val shoonyaSessionToken: String = "",
    val deribitClientId: String = "",
    val deribitClientSecret: String = "",
    val deltaApiKey: String = "",
    val deltaUseGlobal: Boolean = false,
    val breezeApiKey: String = "",
    val breezeSessionToken: String = "",
    val simulatedTickIntervalMs: Long = 1000L,
    val telegramAlertsEnabled: Boolean = false,
    val telegramBotToken: String = "",
    val telegramChatId: String = ""
) {
    fun hasAngelOneCredentials(): Boolean =
        angelOneApiKey.isNotBlank() &&
            angelOneClientCode.isNotBlank() &&
            angelOnePin.isNotBlank() &&
            angelOneTotpSecret.isNotBlank()

    fun hasUpstoxCredentials(): Boolean = upstoxAccessToken.isNotBlank()

    fun hasKiteCredentials(): Boolean = kiteApiKey.isNotBlank() && kiteAccessToken.isNotBlank()

    fun hasDhanCredentials(): Boolean = dhanClientId.isNotBlank() && dhanAccessToken.isNotBlank()

    fun hasShoonyaCredentials(): Boolean =
        shoonyaUserId.isNotBlank() && shoonyaSessionToken.isNotBlank()

    fun hasBreezeCredentials(): Boolean =
        breezeApiKey.isNotBlank() && breezeSessionToken.isNotBlank()

    fun hasTelegramCredentials(): Boolean =
        telegramBotToken.isNotBlank() && telegramChatId.isNotBlank()

    companion object {
        fun defaultSegmentConfigs(hasAngelOneCreds: Boolean = false): Map<MarketSegment, SegmentFeedConfig> {
            val indianFeed = if (hasAngelOneCreds) FeedType.ANGEL_ONE_LIVE else FeedType.SIMULATED
            return mapOf(
                MarketSegment.NSE to SegmentFeedConfig(MarketSegment.NSE, indianFeed, true),
                MarketSegment.BSE to SegmentFeedConfig(MarketSegment.BSE, indianFeed, true),
                MarketSegment.MCX to SegmentFeedConfig(MarketSegment.MCX, indianFeed, true),
                MarketSegment.CRYPTO to SegmentFeedConfig(MarketSegment.CRYPTO, FeedType.BINANCE_LIVE, true),
                MarketSegment.US_STOCK to SegmentFeedConfig(MarketSegment.US_STOCK, FeedType.US_STOCKS_LIVE, true),
                MarketSegment.FOREX to SegmentFeedConfig(MarketSegment.FOREX, FeedType.FOREX_LIVE, true)
            )
        }
    }
}
