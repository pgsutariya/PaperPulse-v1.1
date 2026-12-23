package com.example.domain.hub

/** Top-level category matching the 7-section analytics menu structure. */
enum class ToolNavCategory(val label: String) {
    MARKETS("Markets"),
    OPTIONS("Options"),
    RESEARCH("Research"),
    STRATEGIES("Strategies"),
    SIGNALS("Signals"),
    TRADE("Trade"),
    LEARN("Learn")
}

/** Style filter pills matching trader workflow tags. */
enum class ToolTradingStyle(val label: String, val badgeLetter: String) {
    ALL("All", "✓"),
    INTRADAY("Intraday", "I"),
    POSITIONAL("Positional", "P"),
    OPTION_BUYING("Option buying", "B"),
    OPTION_SELLING("Option selling", "S"),
    EXPIRY_DAY("Expiry day", "E"),
    HEDGING("Hedging", "H")
}

/** Honest availability indicator — no artificial Pro/Max paywall locks. */
enum class ToolAvailability(val badge: String) {
    LIVE("LIVE"),
    NEXT("NEXT")
}

/** Strongly-typed navigation target inside PaperPulse for every [ToolAvailability.LIVE] item. */
sealed interface ToolDestination {
    data object Watchlist : ToolDestination
    data object Heatmaps : ToolDestination
    data object Signals : ToolDestination
    data object Positions : ToolDestination
    data object Orders : ToolDestination
    data object Journal : ToolDestination
    data object FeedSettings : ToolDestination
    data object News : ToolDestination
    data object EconomicCalendar : ToolDestination
    data object Setups : ToolDestination
    data object StrategyWorkbench : ToolDestination
    data object StrategyCoaches : ToolDestination
    data object MultiChart : ToolDestination
    data object GoCharting : ToolDestination
    data object LipiScript : ToolDestination
    data object DualScalp : ToolDestination
    data object ChartActive : ToolDestination
    data object SpreadChart : ToolDestination
    data class OptionChain(val underlying: String = "NIFTY", val initialTab: Int = 0) : ToolDestination
    data class MarketPulse(val initialTab: Int = 0) : ToolDestination
    data class QuantDesk(val initialTab: Int = 0) : ToolDestination
    data class StudyHub(val initialTab: Int = 0) : ToolDestination
    data class NseEodDesk(val initialTab: Int = 0) : ToolDestination
    data object BrokerRouter : ToolDestination
    data object OptionsClub : ToolDestination
}

/** Single entry in the style-filtered Tool Hub registry. */
data class ToolRegistryItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: ToolNavCategory,
    val subGroup: String,
    val styles: Set<ToolTradingStyle>,
    val availability: ToolAvailability,
    val destination: ToolDestination? = null,
    val roadmapNote: String? = null
)

/**
 * Complete Quantsapp-style catalog mapped honestly onto PaperPulse's real live screens.
 * Items not yet implemented are clearly marked [ToolAvailability.NEXT] with a roadmap phase note.
 */
object ToolHubRegistry {

    private val allStyles: Set<ToolTradingStyle> = setOf(
        ToolTradingStyle.INTRADAY,
        ToolTradingStyle.POSITIONAL,
        ToolTradingStyle.OPTION_BUYING,
        ToolTradingStyle.OPTION_SELLING,
        ToolTradingStyle.EXPIRY_DAY,
        ToolTradingStyle.HEDGING
    )

    val items: List<ToolRegistryItem> = listOf(
        // ==================== MARKETS ====================
        ToolRegistryItem(
            id = "mkt_global",
            title = "Global Markets",
            subtitle = "US, Asia, Europe indices, FX & Crypto live pulse",
            category = ToolNavCategory.MARKETS,
            subGroup = "Market pulse",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.MarketPulse(initialTab = 0)
        ),
        ToolRegistryItem(
            id = "mkt_gift_nifty",
            title = "GIFT Nifty & VIX",
            subtitle = "Overnight cue & India VIX sentiment dashboard",
            category = ToolNavCategory.MARKETS,
            subGroup = "Market pulse",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.MarketPulse(initialTab = 0)
        ),
        ToolRegistryItem(
            id = "mkt_adv_dec",
            title = "Advance Decline",
            subtitle = "Equal-weight vs. index-weighted breadth",
            category = ToolNavCategory.MARKETS,
            subGroup = "Market pulse",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL, ToolTradingStyle.EXPIRY_DAY),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Heatmaps
        ),
        ToolRegistryItem(
            id = "mkt_heatmap",
            title = "Heat Map",
            subtitle = "Sector & constituent intraday strength map",
            category = ToolNavCategory.MARKETS,
            subGroup = "Market pulse",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Heatmaps
        ),
        ToolRegistryItem(
            id = "mkt_index_contrib",
            title = "Index Contribution",
            subtitle = "Big 3 / Big 10 Nifty heavyweight point impact",
            category = ToolNavCategory.MARKETS,
            subGroup = "Market pulse",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.MarketPulse(initialTab = 0)
        ),
        ToolRegistryItem(
            id = "mkt_gainer_loser",
            title = "Gainers & Losers",
            subtitle = "Top movers sorted by % change & volume",
            category = ToolNavCategory.MARKETS,
            subGroup = "Movers",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Heatmaps
        ),
        ToolRegistryItem(
            id = "mkt_intraday_movers",
            title = "Day's High-Low & Movers",
            subtitle = "Range expansion & breakout stock scanner",
            category = ToolNavCategory.MARKETS,
            subGroup = "Movers",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.OPTION_BUYING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Setups
        ),
        ToolRegistryItem(
            id = "mkt_breadth_oi",
            title = "Futures OI Breadth",
            subtitle = "Long / short build-up across F&O universe",
            category = ToolNavCategory.MARKETS,
            subGroup = "Futures OI",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 0)
        ),
        ToolRegistryItem(
            id = "mkt_ban_list",
            title = "F&O Ban List & MWPL",
            subtitle = "NSE 95% MWPL ban tracker & possible entrants (CSV / Sync)",
            category = ToolNavCategory.MARKETS,
            subGroup = "F&O ban & limits",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.NseEodDesk(initialTab = 0)
        ),
        ToolRegistryItem(
            id = "mkt_fii_dii",
            title = "FII / DII Cash Flow",
            subtitle = "Institutional net buying & selling flows",
            category = ToolNavCategory.MARKETS,
            subGroup = "Flows & participants",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.MarketPulse(initialTab = 0)
        ),
        ToolRegistryItem(
            id = "mkt_participant_oi",
            title = "Participant OI",
            subtitle = "Client, DII, FII & Pro index futures/options positioning",
            category = ToolNavCategory.MARKETS,
            subGroup = "Flows & participants",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.NseEodDesk(initialTab = 1)
        ),
        ToolRegistryItem(
            id = "mkt_news",
            title = "Market News",
            subtitle = "Live headlines & symbol-linked catalysts",
            category = ToolNavCategory.MARKETS,
            subGroup = "News & calendar",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.News
        ),
        ToolRegistryItem(
            id = "mkt_econ_cal",
            title = "Economic Calendar",
            subtitle = "RBI, Fed, CPI & macro event releases",
            category = ToolNavCategory.MARKETS,
            subGroup = "News & calendar",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.EconomicCalendar
        ),
        ToolRegistryItem(
            id = "mkt_result_cal",
            title = "Result Calendar",
            subtitle = "Quarterly earnings dates & implied move prep",
            category = ToolNavCategory.MARKETS,
            subGroup = "News & calendar",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.NseEodDesk(initialTab = 3)
        ),

        // ==================== OPTIONS ====================
        ToolRegistryItem(
            id = "opt_chain",
            title = "Option Chain & Greeks",
            subtitle = "Live calls/puts, IV, Delta, Gamma, Theta & Vega",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Chain & OI",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 0)
        ),
        ToolRegistryItem(
            id = "opt_chain_what_if",
            title = "Chain What-If",
            subtitle = "Simulate Spot %, IV % & DTE shifts across strikes",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Chain & OI",
            styles = setOf(ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
        ),
        ToolRegistryItem(
            id = "opt_open_interest",
            title = "Open Interest & Max Pain",
            subtitle = "Call/Put OI walls, ΔOI & expiry pain level",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Chain & OI",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.EXPIRY_DAY),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 0)
        ),
        ToolRegistryItem(
            id = "opt_multi_strike_oi",
            title = "Multi-Strike OI",
            subtitle = "1-min recorded OI evolution lines for selected strikes",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Chain & OI",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 5)
        ),
        ToolRegistryItem(
            id = "opt_uoa",
            title = "Unusual Option Activity",
            subtitle = "High volume-to-OI spikes, IV surges & Built-up quadrants",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Chain & OI",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.OPTION_BUYING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
        ),
        ToolRegistryItem(
            id = "opt_vrp_iv",
            title = "IV / HV & VRP Lab",
            subtitle = "Volatility risk premium & rich/cheap vol regime",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Volatility",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 1)
        ),
        ToolRegistryItem(
            id = "opt_vol_grid",
            title = "Vol Grid & Skew Matrix",
            subtitle = "Moneyness × DTE IV grid, skew & butterfly curvature",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Volatility",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
        ),
        ToolRegistryItem(
            id = "opt_straddle",
            title = "Straddle / Strangle Chart",
            subtitle = "Combined ATM / ±1 Strangle premium vs. running VWAP",
            category = ToolNavCategory.OPTIONS,
            subGroup = "Volatility",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.EXPIRY_DAY),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 5)
        ),
        ToolRegistryItem(
            id = "opt_pcr_pain",
            title = "PCR & Option Pain",
            subtitle = "OI PCR, Volume PCR & writer pain strike",
            category = ToolNavCategory.OPTIONS,
            subGroup = "PCR & expiry",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Setups
        ),
        ToolRegistryItem(
            id = "opt_gex",
            title = "GEX - Gamma Exposure",
            subtitle = "Net dealer gamma by strike & zero-gamma flip",
            category = ToolNavCategory.OPTIONS,
            subGroup = "PCR & expiry",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
        ),
        ToolRegistryItem(
            id = "opt_rollover",
            title = "Rollover & History",
            subtitle = "Monthly series rollover % & roll cost from Bhavcopy CSV",
            category = ToolNavCategory.OPTIONS,
            subGroup = "PCR & expiry",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.NseEodDesk(initialTab = 2)
        ),

        // ==================== RESEARCH ====================
        ToolRegistryItem(
            id = "res_chart_trade",
            title = "Chart & Trade",
            subtitle = "Interactive candlesticks, SMC levels & indicators",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Charts",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.ChartActive
        ),
        ToolRegistryItem(
            id = "res_gocharting",
            title = "GoCharting OSS Studio",
            subtitle = "Full web charting with custom drawing tools",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Charts",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.GoCharting
        ),
        ToolRegistryItem(
            id = "res_multi_chart",
            title = "Multi-Chart (2×2)",
            subtitle = "4 synchronized panes for index + heavyweights",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Charts",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.EXPIRY_DAY),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.MultiChart
        ),
        ToolRegistryItem(
            id = "res_lipi_script",
            title = "Lipi Script & Indicators",
            subtitle = "Custom indicator scripting & composer studio",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Charts",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.LipiScript
        ),
        ToolRegistryItem(
            id = "res_spread_chart",
            title = "Comparative / Ratio Chart",
            subtitle = "Synthetic A / B spread candlestick chart",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Relative performance",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.SpreadChart
        ),
        ToolRegistryItem(
            id = "res_historical_oi",
            title = "Historical Scrip & Sector OI",
            subtitle = "Multi-day OI cycle & percentile rankings",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Historical OI",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.NseEodDesk(initialTab = 5)
        ),
        ToolRegistryItem(
            id = "res_seasonality",
            title = "Price & Sector Seasonality",
            subtitle = "Monthly return win-rate matrix over multi-year data",
            category = ToolNavCategory.RESEARCH,
            subGroup = "Seasonality & results",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.NseEodDesk(initialTab = 4)
        ),

        // ==================== STRATEGIES ====================
        ToolRegistryItem(
            id = "str_architect",
            title = "Options Architect & Payoff",
            subtitle = "Multi-leg builder, breakevens, Greeks & payoff chart",
            category = ToolNavCategory.STRATEGIES,
            subGroup = "Build",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 2)
        ),
        ToolRegistryItem(
            id = "str_ratio_margin",
            title = "Ratio Spread & Margin Lab",
            subtitle = "Caveman / calendar / ratio templates & margin rules",
            category = ToolNavCategory.STRATEGIES,
            subGroup = "Build",
            styles = setOf(ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.QuantDesk(initialTab = 2)
        ),
        ToolRegistryItem(
            id = "str_optimizer",
            title = "Strategy Optimizer",
            subtitle = "Target price / date auto-rank best risk-reward legs",
            category = ToolNavCategory.STRATEGIES,
            subGroup = "Optimize",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
        ),
        ToolRegistryItem(
            id = "str_repair",
            title = "Strategy Repair",
            subtitle = "Auto-generate 1×2 ratio & collar adjustments for losing legs",
            category = ToolNavCategory.STRATEGIES,
            subGroup = "Optimize",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
        ),
        ToolRegistryItem(
            id = "str_workbench",
            title = "Strategy Workbench & Sim",
            subtitle = "Scanner, Trailing ATR, Dynamic Micro SL, simulator & rules",
            category = ToolNavCategory.STRATEGIES,
            subGroup = "Backtest",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.StrategyWorkbench
        ),
        ToolRegistryItem(
            id = "str_calculators",
            title = "Margin & Option Calculators",
            subtitle = "2.6 range, pivot, position sizer & Black-Scholes",
            category = ToolNavCategory.STRATEGIES,
            subGroup = "Calculators",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.StudyHub(initialTab = 0)
        ),

        // ==================== SIGNALS ====================
        ToolRegistryItem(
            id = "sig_dual_scalp",
            title = "Option Scalping (Dual Spot)",
            subtitle = "Split Spot + Option chart, 11 EMA, VWAP & Camarilla",
            category = ToolNavCategory.SIGNALS,
            subGroup = "Quant models",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.EXPIRY_DAY),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.DualScalp
        ),
        ToolRegistryItem(
            id = "sig_setups",
            title = "Trap & Liquidity Setups",
            subtitle = "Armed setups, sniper tier record & option scores",
            category = ToolNavCategory.SIGNALS,
            subGroup = "Quant models",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.OPTION_BUYING, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Setups
        ),
        ToolRegistryItem(
            id = "sig_feed",
            title = "Signals Feed & Caveman Gate",
            subtitle = "Real-time trade ideas with optional 7/7 safety gate",
            category = ToolNavCategory.SIGNALS,
            subGroup = "Quant models",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Signals
        ),
        ToolRegistryItem(
            id = "sig_pair_coint",
            title = "Engle-Granger Pair Lab",
            subtitle = "ADF + MacKinnon (1991), ECM α, ADL(1,1) & Z-Score",
            category = ToolNavCategory.SIGNALS,
            subGroup = "Pair trading",
            styles = setOf(ToolTradingStyle.POSITIONAL, ToolTradingStyle.HEDGING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.QuantDesk(initialTab = 3)
        ),
        ToolRegistryItem(
            id = "sig_zone_scan",
            title = "Nifty 100 Zone Scan",
            subtitle = "Automated S/R floor & roof proximity scanner",
            category = ToolNavCategory.SIGNALS,
            subGroup = "Ideas",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.POSITIONAL),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.StudyHub(initialTab = 2)
        ),
        ToolRegistryItem(
            id = "sig_alerts",
            title = "Price & Alert Planner",
            subtitle = "Planned trigger levels & Telegram-ready setups",
            category = ToolNavCategory.SIGNALS,
            subGroup = "Alerts",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.StudyHub(initialTab = 1)
        ),

        // ==================== TRADE ====================
        ToolRegistryItem(
            id = "trd_watchlist",
            title = "Watchlist",
            subtitle = "Multi-asset quotes across NSE, MCX & Crypto F&O",
            category = ToolNavCategory.TRADE,
            subGroup = "Trading",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Watchlist
        ),
        ToolRegistryItem(
            id = "trd_orders",
            title = "Orders & Brackets",
            subtitle = "Pending orders, fills, SL/Target & cancellation",
            category = ToolNavCategory.TRADE,
            subGroup = "Trading",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Orders
        ),
        ToolRegistryItem(
            id = "trd_positions",
            title = "Positions",
            subtitle = "Open exposure, unrealized P&L & 1-tap square off",
            category = ToolNavCategory.TRADE,
            subGroup = "Trading",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Positions
        ),
        ToolRegistryItem(
            id = "trd_journal",
            title = "Journal & Daily Tribe Check",
            subtitle = "Closed trades, R-multiples & Caveman discipline log",
            category = ToolNavCategory.TRADE,
            subGroup = "Trading",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.Journal
        ),
        ToolRegistryItem(
            id = "trd_feed_settings",
            title = "Live Feeds & Broker Links",
            subtitle = "Angel One stream, MCX WS, Crypto F&O & Telegram",
            category = ToolNavCategory.TRADE,
            subGroup = "Brokers & API",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.FeedSettings
        ),
        ToolRegistryItem(
            id = "trd_static_ip",
            title = "Static IP Broker Router",
            subtitle = "SEBI-compliant multi-broker VPS order relay",
            category = ToolNavCategory.TRADE,
            subGroup = "Brokers & API",
            styles = setOf(ToolTradingStyle.INTRADAY, ToolTradingStyle.EXPIRY_DAY, ToolTradingStyle.OPTION_SELLING),
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.BrokerRouter
        ),

        // ==================== LEARN ====================
        ToolRegistryItem(
            id = "lrn_classroom",
            title = "Classroom & Strategy Modules",
            subtitle = "Structured lessons, risk rules & playbook notes",
            category = ToolNavCategory.LEARN,
            subGroup = "Self Learning",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.StudyHub(initialTab = 3)
        ),
        ToolRegistryItem(
            id = "lrn_coaches",
            title = "Strategy Coaches",
            subtitle = "Guided multi-persona reviews & portfolio audit",
            category = ToolNavCategory.LEARN,
            subGroup = "Self Learning",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.StrategyCoaches
        ),
        ToolRegistryItem(
            id = "lrn_webinars",
            title = "Live Courses & Options Club",
            subtitle = "Scheduled live events & community workshops",
            category = ToolNavCategory.LEARN,
            subGroup = "Live",
            styles = allStyles,
            availability = ToolAvailability.LIVE,
            destination = ToolDestination.OptionsClub
        )
    )

    fun filter(
        category: ToolNavCategory,
        style: ToolTradingStyle = ToolTradingStyle.ALL,
        query: String = ""
    ): List<ToolRegistryItem> {
        val q = query.trim().lowercase()
        return items.filter { item ->
            val catMatch = if (q.isNotBlank()) true else item.category == category
            val styleMatch = style == ToolTradingStyle.ALL || style in item.styles
            val queryMatch = q.isBlank() ||
                item.title.lowercase().contains(q) ||
                item.subtitle.lowercase().contains(q) ||
                item.subGroup.lowercase().contains(q)
            catMatch && styleMatch && queryMatch
        }
    }

    fun liveCountFor(category: ToolNavCategory): Pair<Int, Int> {
        val catItems = items.filter { it.category == category }
        val live = catItems.count { it.availability == ToolAvailability.LIVE }
        return live to catItems.size
    }

    fun totalLiveCount(): Pair<Int, Int> =
        items.count { it.availability == ToolAvailability.LIVE } to items.size
}
