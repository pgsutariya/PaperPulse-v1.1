package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object WatchlistRoute

@Serializable
data object HeatmapsRoute

@Serializable
data object SignalsRoute

@Serializable
data class InstrumentDetailRoute(
    val symbol: String,
    val prefillSide: String? = null,
    val prefillEntry: String? = null,
    val prefillSl: String? = null,
    val prefillTarget: String? = null,
    val prefillProduct: String? = null,
    val prefillValidity: String? = null,
    /** Whole units, not lots. The rebalancer sends the share count it worked out. */
    val prefillQuantity: String? = null,
    val prefillStrategyTag: String? = null
)

@Serializable
data object PositionsRoute

@Serializable
data object OrdersRoute

@Serializable
data object JournalRoute

@Serializable
data object FeedSettingsRoute

/** Candlestick chart + indicator / SMC / strategy analysis for one instrument. */
@Serializable
data class ChartRoute(
    val symbol: String,
    val timeframe: String? = null,
    val analyticalMode: Boolean = false,
    val showOptionChainModal: Boolean = false
)

/** Synthetic spread or ratio candlestick chart (e.g. RELIANCE / NIFTY) powered by Lightweight Charts. */
@Serializable
data class SpreadChartRoute(
    val symbolA: String = "RELIANCE",
    val symbolB: String = "NIFTY"
)

/** Phase 6.3 Multi-Chart layout (up to 4 concurrent Lightweight Charts WebView cells, configurable). */
@Serializable
data class MultiChartRoute(
    val workspaceId: String? = null
)

@Serializable
data class OptionChainRoute(
    val initialUnderlying: String = "NIFTY",
    val initialTab: Int = 0
)

@Serializable
data object NewsRoute

/** Scheduled economic releases and policy decisions, filtered by segment. */
@Serializable
data object EconomicCalendarRoute

@Serializable
data class MarketPulseRoute(
    val initialTab: Int = 0
)

@Serializable
data object StrategyCoachesRoute

/** Setup scanner, outcome simulator, tax lots, rebalancer and screener. */
@Serializable
data object StrategyWorkbenchRoute

/** Lipi-style scripting studio, 32+ indicators, Indicator-on-Indicator composer, and chart drawing tools. */
@Serializable
data class LipiScriptRoute(
    val symbol: String = "RELIANCE"
)

/** Dedicated GoCharting Open-Source Charting Library screen (coexists alongside Lightweight Charts). */
@Serializable
data class GoChartingRoute(
    val symbol: String = "RELIANCE"
)

/** Dedicated Global Market instrument analytical view + interactive chart. */
@Serializable
data class GlobalInstrumentDetailRoute(
    val symbol: String
)

/** Quant & Growthvista Desk: Growthvista SOP, 3-Continuation 1:2, Option Ratio Spreads & Margin, Pair Z-Score. */
@Serializable
data class QuantDeskRoute(
    val initialTab: Int = 0,
    val symbol: String = "RELIANCE"
)


/** Setups dashboard: what the scanner has armed, each tier's record, and the option-chain scores. */
@Serializable
data object SetupsRoute

/** Calculators, alert planner, Nifty 100 zone scan and lessons. Tabs: 0 calculators, 1 planner, 2 scan, 3 learn. */
@Serializable
data class StudyHubRoute(val initialTab: Int = 0)

/** Split Spot + Option Dual Scalp Chart screen with 11 EMA, VWAP, Camarilla Pivots & 1-tap scalp execution. */
@Serializable
data class DualScalpChartRoute(val initialSpotSymbol: String = "NIFTY")

/** Style-filtered Quantsapp-style Tool Hub organizing every live desk and planned roadmap tool. */
@Serializable
data class ToolHubRoute(val initialCategory: String = "MARKETS")

/** Phase 3 NSE EOD Desk: Ban List / MWPL, Participant OI, and Rollover %. */
@Serializable
data class NseEodDeskRoute(val initialTab: Int = 0)

/** Phase 4 Static IP Broker Router: SEBI-compliant multi-broker VPS relay config & /health tester. */
@Serializable
data object BrokerRouterRoute

/** Phase 4 Options Club & Live Sessions: Playbook modules, persistent bookmarks & daily checklist. */
@Serializable
data object OptionsClubRoute

/** Standalone read-only Fundamental & Dividend Research Screener (isolated from signals/orders/alerts). */
@Serializable
data object ResearchScreenerRoute

