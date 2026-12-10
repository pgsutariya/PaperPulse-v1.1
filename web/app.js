(() => {
  "use strict";

  const STORAGE_KEY = "paperpulse_web_state_v2";
  const DEFAULT_CAPITAL = 1000000;
  const INR_PER_USD_FALLBACK = 84.5;
  const TROY_OZ_TO_10G = 10 / 31.1034768;
  const TROY_OZ_TO_1KG = 1000 / 31.1034768;

  // Rule-book for the engines ported from the trader skill packs (see strategy.js).
  // Budget tracks the paper capital so the limits mean something out of the box.
  const DEFAULT_TRADER_RULES = {
    budget: DEFAULT_CAPITAL,
    cashBufferPct: 10,
    maxPositionPct: 75,
    maxOrderInr: 500000,
    minOrderInr: 500,
    maxLossPerTradeInr: 5000,
    maxDailyLossInr: 15000,
    maxTradesPerDay: 10,
    maxOrdersPerDay: 30,
    minRewardRisk: 1.0,
    requireStop: false,
    noEntriesBefore: "09:15",
    noEntriesAfter: "15:10",
    flatBy: "15:15",
  };

  // Screener metrics, computed from this app's own price data (so: technical,
  // not fundamental). `numeric` drives which ones can be ranked by and whether
  // the rule's value field is a number box or free text.
  const SCREEN_METRICS = [
    { key: "ltp", label: "Last price", numeric: true },
    { key: "changePct", label: "Day change %", numeric: true },
    { key: "rsi14", label: "RSI 14 (daily)", numeric: true },
    { key: "vsHigh20Pct", label: "% vs 20-day high", numeric: true },
    { key: "vsMa20Pct", label: "% vs 20-day average", numeric: true },
    { key: "range5Pct", label: "5-day range %", numeric: true },
    { key: "runPct", label: "10-day run %", numeric: true },
    { key: "segment", label: "Segment", numeric: false },
  ];

  const DEFAULT_SCREEN_RULES = [
    { metric: "rsi14", op: "between", value: [40, 70] },
    { metric: "vsMa20Pct", op: ">", value: 0 },
    { metric: "changePct", op: ">", value: 0 },
  ];

  // =========================================================================
  // 1. INSTRUMENT CATALOG (NSE, BSE, MCX, F&O, CRYPTO, CRYPTO F&O)
  // =========================================================================
  const SEED_INSTRUMENTS = [
    // NSE Indices
    { symbol: "NIFTY50", name: "NIFTY 50 Index", segment: "NSE", type: "INDEX", category: "INDEX", currency: "₹", lotSize: 75, tickSize: 0.05, ltp: 24380.50, prevClose: 24250.00, yahooSym: "^NSEI", volPct: 0.0005 },
    { symbol: "BANKNIFTY", name: "NIFTY Bank Index", segment: "NSE", type: "INDEX", category: "INDEX", currency: "₹", lotSize: 30, tickSize: 0.05, ltp: 52140.00, prevClose: 51890.00, yahooSym: "^NSEBANK", volPct: 0.0006 },
    // NSE Stocks
    { symbol: "RELIANCE", name: "Reliance Industries", segment: "NSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 1324.40, prevClose: 1312.10, yahooSym: "RELIANCE.NS", volPct: 0.0008 },
    { symbol: "TCS", name: "Tata Consultancy Services", segment: "NSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 4128.75, prevClose: 4096.20, yahooSym: "TCS.NS", volPct: 0.0007 },
    { symbol: "HDFCBANK", name: "HDFC Bank Ltd", segment: "NSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 1742.50, prevClose: 1730.00, yahooSym: "HDFCBANK.NS", volPct: 0.0007 },
    { symbol: "INFY", name: "Infosys Ltd", segment: "NSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 1864.20, prevClose: 1848.60, yahooSym: "INFY.NS", volPct: 0.0008 },
    { symbol: "TATAMOTORS", name: "Tata Motors Passenger Vehicles (TMPV)", segment: "NSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 896.30, prevClose: 904.10, yahooSym: "TMPV.NS", exchangeSymbol: "TMPV", volPct: 0.0011 },
    // NSE F&O (Anchored to live ^NSEI / ^NSEBANK spot quotes!)
    { symbol: "NIFTY-FUT", name: "NIFTY Current Month Fut", segment: "NSE", type: "FUTURES", category: "FNO", currency: "₹", lotSize: 75, tickSize: 0.05, ltp: 24445.00, prevClose: 24315.00, underlyingSym: "NIFTY50", basisPoints: 65, volPct: 0.0006 },
    { symbol: "BANKNIFTY-FUT", name: "BANKNIFTY Current Fut", segment: "NSE", type: "FUTURES", category: "FNO", currency: "₹", lotSize: 30, tickSize: 0.05, ltp: 52290.00, prevClose: 52040.00, underlyingSym: "BANKNIFTY", basisPoints: 150, volPct: 0.0007 },
    { symbol: "NIFTY24400CE", name: "NIFTY 24400 Call Opt", segment: "NSE", type: "OPTIONS", category: "FNO", currency: "₹", lotSize: 75, tickSize: 0.05, ltp: 186.50, prevClose: 162.40, underlyingSym: "NIFTY50", optionType: "CE", strike: 24400, volPct: 0.0038 },
    { symbol: "NIFTY24400PE", name: "NIFTY 24400 Put Opt", segment: "NSE", type: "OPTIONS", category: "FNO", currency: "₹", lotSize: 75, tickSize: 0.05, ltp: 164.20, prevClose: 185.10, underlyingSym: "NIFTY50", optionType: "PE", strike: 24400, volPct: 0.0038 },
    { symbol: "BANKNIFTY52000CE", name: "BANKNIFTY 52000 Call", segment: "NSE", type: "OPTIONS", category: "FNO", currency: "₹", lotSize: 30, tickSize: 0.05, ltp: 448.00, prevClose: 392.00, underlyingSym: "BANKNIFTY", optionType: "CE", strike: 52000, volPct: 0.0042 },
    // BSE Index & Stocks
    { symbol: "SENSEX", name: "BSE SENSEX Index", segment: "BSE", type: "INDEX", category: "INDEX", currency: "₹", lotSize: 20, tickSize: 0.05, ltp: 80120.40, prevClose: 79840.00, yahooSym: "^BSESN", volPct: 0.0005 },
    { symbol: "SBIN-BSE", name: "State Bank of India", segment: "BSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 824.80, prevClose: 816.20, yahooSym: "SBIN.BO", volPct: 0.0009 },
    { symbol: "BHARTIARTL-BSE", name: "Bharti Airtel Ltd", segment: "BSE", type: "EQUITY", category: "STOCK", currency: "₹", lotSize: 1, tickSize: 0.05, ltp: 1654.10, prevClose: 1639.00, yahooSym: "BHARTIARTL.BO", volPct: 0.0008 },
    // MCX Commodities (Live Yahoo Global Futures × Live USD/INR)
    { symbol: "GOLDM-FUT", name: "MCX Gold Mini (10g)", segment: "MCX", type: "FUTURES", category: "MCX", currency: "₹", lotSize: 10, tickSize: 1, ltp: 76840.00, prevClose: 76310.00, yahooSym: "GC=F", mcxConv: "GOLD_10G", volPct: 0.0005 },
    { symbol: "SILVERM-FUT", name: "MCX Silver Mini (1kg)", segment: "MCX", type: "FUTURES", category: "MCX", currency: "₹", lotSize: 5, tickSize: 1, ltp: 91420.00, prevClose: 90650.00, yahooSym: "SI=F", mcxConv: "SILVER_1KG", volPct: 0.0008 },
    { symbol: "CRUDEOIL-FUT", name: "MCX Crude Oil (bbl)", segment: "MCX", type: "FUTURES", category: "MCX", currency: "₹", lotSize: 100, tickSize: 1, ltp: 5940.00, prevClose: 5892.00, yahooSym: "CL=F", mcxConv: "CRUDE_BBL", volPct: 0.0012 },
    { symbol: "NATURALGAS-FUT", name: "MCX Natural Gas", segment: "MCX", type: "FUTURES", category: "MCX", currency: "₹", lotSize: 1250, tickSize: 0.1, ltp: 238.40, prevClose: 234.10, yahooSym: "NG=F", mcxConv: "NATGAS", volPct: 0.0018 },
    // Crypto Spot (Live Binance WS + REST)
    { symbol: "BTCUSDT", name: "Bitcoin / USDT Spot", segment: "CRYPTO", type: "CRYPTO", category: "CRYPTO", currency: "$", lotSize: 1, tickSize: 0.01, ltp: 91450.00, prevClose: 89920.00, binanceSym: "BTCUSDT", volPct: 0.0012 },
    { symbol: "ETHUSDT", name: "Ethereum / USDT Spot", segment: "CRYPTO", type: "CRYPTO", category: "CRYPTO", currency: "$", lotSize: 1, tickSize: 0.01, ltp: 3180.00, prevClose: 3115.00, binanceSym: "ETHUSDT", volPct: 0.0015 },
    { symbol: "SOLUSDT", name: "Solana / USDT Spot", segment: "CRYPTO", type: "CRYPTO", category: "CRYPTO", currency: "$", lotSize: 1, tickSize: 0.01, ltp: 214.60, prevClose: 206.40, binanceSym: "SOLUSDT", volPct: 0.0020 },
    // Crypto F&O Perpetuals (Live Binance Spot + Funding Basis)
    { symbol: "BTCUSDT-PERP", name: "BTC Perpetual Futures", segment: "CRYPTO", type: "FUTURES", category: "CRYPTO_FNO", currency: "$", lotSize: 1, tickSize: 0.01, ltp: 91495.00, prevClose: 89960.00, binanceSym: "BTCUSDT", basisPct: 0.0005, volPct: 0.0013 },
    { symbol: "ETHUSDT-PERP", name: "ETH Perpetual Futures", segment: "CRYPTO", type: "FUTURES", category: "CRYPTO_FNO", currency: "$", lotSize: 1, tickSize: 0.01, ltp: 3182.50, prevClose: 3117.00, binanceSym: "ETHUSDT", basisPct: 0.0006, volPct: 0.0016 },
  ];

  const TF_SECONDS = {
    "1m": 60, "5m": 300, "15m": 900, "75m": 4500, "125m": 7500, "1H": 3600,
    "1D": 86400, "1W": 604800, "1M": 2592000,
  };
  // 75m, 125m and quarterly bars are built here from a finer series (see shared/zones.js):
  // neither Binance nor Yahoo serves them, and both must start at the 09:15 open.
  const BINANCE_TF = {
    "1m": "1m", "5m": "5m", "15m": "15m", "75m": "15m", "125m": "5m", "1H": "1h",
    "1D": "1d", "1W": "1w", "1M": "1M", "3M": "1M",
  };
  const YAHOO_TF = {
    "1m": { interval: "1m", range: "1d" },
    "5m": { interval: "5m", range: "5d" },
    "15m": { interval: "15m", range: "5d" },
    "75m": { interval: "15m", range: "60d" },
    "125m": { interval: "5m", range: "60d" },
    "1H": { interval: "60m", range: "1mo" },
    "1D": { interval: "1d", range: "1y" },
    "1W": { interval: "1wk", range: "5y" },
    "1M": { interval: "1mo", range: "10y" },
    "3M": { interval: "1mo", range: "10y" },
  };
  const RESAMPLED_TF = new Set(["75m", "125m", "3M"]);
  const Zones = window.PaperPulseZones || null;
  const Angel = window.PaperPulseAngel || null;

  /**
   * The Angel One exchange and symbol for an NSE or BSE cash instrument or index, or null for
   * anything Angel One does not cover here (crypto, MCX contracts, derived F&O).
   */
  const FNO_UNDERLYING = { NIFTY50: "NIFTY", BANKNIFTY: "BANKNIFTY" };

  function angelRef(inst) {
    if (!inst) return null;
    if (inst.underlyingSym) {
      // Index F&O: the nearest listed contract (shared/data via tools/zones/fno-contracts.cjs).
      const name = FNO_UNDERLYING[inst.underlyingSym];
      if (!name) return null;
      if (inst.type === "FUTURES") return { exchange: "NFO", symbol: `FUT:${name}` };
      if (inst.type === "OPTIONS" && inst.strike && inst.optionType) {
        return { exchange: "NFO", symbol: `OPT:${name}:${inst.strike}:${inst.optionType}` };
      }
      return null;
    }
    if (inst.segment === "MCX" && inst.type === "FUTURES") {
      return { exchange: "MCX", symbol: `FUT:${inst.symbol.replace(/-FUT$/, "")}` };
    }
    // exchangeSymbol: the listing's current name where it has changed (TATAMOTORS now trades as
    // TMPV after the demerger); the app keeps the old name so saved positions still match.
    if (inst.segment === "NSE" && (inst.type === "EQUITY" || inst.type === "INDEX")) return { exchange: "NSE", symbol: inst.exchangeSymbol || inst.symbol };
    if (inst.segment === "BSE" && (inst.type === "EQUITY" || inst.type === "INDEX")) return { exchange: "BSE", symbol: inst.symbol.replace(/-BSE$/, "") };
    return null;
  }
  const angelLive = () => Boolean(Angel && Angel.connected());
  /** Priced by Angel One right now (not just eligible): F&O stops following spot, MCX stops following Yahoo. */
  const angelPriced = (inst) => angelLive() && String(inst.source || "").startsWith("Angel One");

  /** Bar calendar for an instrument: crypto 24x7, MCX from 09:00 on real MCX data, NSE/BSE from 09:15. */
  function sessionFor(inst) {
    if (inst.binanceSym) return "24x7";
    if (inst.segment === "MCX") return angelPriced(inst) ? "MCX" : "24x7";
    return "NSE";
  }

  // Declared before loadState() runs: a const read before its line throws, and that stopped
  // the whole app from starting.
  const DEFAULT_SOUND_ALERTS = {
    enabled: true,
    highBreakout: true,
    lowBreakdown: true,
    volatilitySpike: true,
    volatilityThresholdPct: 0.75,
    cooldownSec: 45,
    volume: 0.80,
  };

  // =========================================================================
  // 2. APPLICATION STATE & PERSISTENCE
  // =========================================================================
  let state = loadState();
  let usdInrRate = INR_PER_USD_FALLBACK;
  let activeRelayIndex = 0;

  // Live runtime market map
  const market = new Map();
  const candlesByKey = new Map(); // key = `${symbol}_${tf}`
  const liveHistoryFetched = new Set();

  SEED_INSTRUMENTS.forEach((inst) => {
    market.set(inst.symbol, {
      ...inst,
      high: inst.ltp * 1.008,
      low: inst.ltp * 0.992,
      open: inst.prevClose,
      isLive: false,
      source: "Simulated",
      lastUpdated: Date.now(),
    });
  });

  // UI runtime state
  let currentTab = "watchlist";
  let currentSegmentFilter = "ALL";
  let currentSearch = "";
  let currentChartSymbol = "NIFTY50";
  let currentTf = "5m";
  let currentChartSubTab = "live";
  let currentSignalSubTab = "active";
  let currentSignalCategory = "ALL";
  let currentSignalDir = "ALL";
  let currentOrderFilter = "ALL";
  let currentJournalSubTab = "trades";
  let currentStrategySubTab = "scanner";
  let currentScannerSegment = "ALL";

  // Chart viewport (TradingView zoom/pan/measure/expand)
  let chartZoomCount = 72; // visible bars
  let chartPanOffset = 0;  // bars from right edge (0 = latest)
  let chartMeasureMode = false;
  let measurePointA = null; // { barIdx, price, time }
  let measurePointB = null;
  let isChartExpanded = false;
  let isDraggingChart = false;
  let dragStartX = 0;
  let dragStartY = 0;
  let dragMovedPx = 0;
  let dragStartOffset = 0;
  let hoverCrosshair = null; // { x, y }
  let lastChartGeom = null;
  let chartClickTradeMode = true;
  let clickOrderDraft = null; // { symbol, price, x, y }

  // Indices Stop Chart (Real-time Cumulative OI Walls & Reversal Zones)
  const iscState = {
    selectedIndex: "NIFTY",
    snapshot: null,
    isLoading: false,
    requestSeq: 0,
    lastFetchedAt: 0,
    liveDeltaBoost: new Map(), // key -> Map(strike -> { callDelta, putDelta })
  };

  // Modal state
  let orderModalSymbol = null;
  let orderModalSide = "BUY";
  let modifyOrderId = null;
  let averagePosId = null;
  let fundsMode = "ADD";

  // Option Chain catalog & runtime state (NSE Indices + NSE F&O Stocks)
  const OPTION_CHAIN_UNDERLYINGS = [
    { key: "NIFTY", label: "NIFTY 50", nseSym: "NIFTY", kind: "index", marketSym: "NIFTY50", yahooSym: "^NSEI", strikeStep: 50, lotSize: 75, baseIv: 13.5, fallbackSpot: 24380.5 },
    { key: "BANKNIFTY", label: "BANK NIFTY", nseSym: "BANKNIFTY", kind: "index", marketSym: "BANKNIFTY", yahooSym: "^NSEBANK", strikeStep: 100, lotSize: 30, baseIv: 15.8, fallbackSpot: 52140.0 },
    { key: "FINNIFTY", label: "FIN NIFTY", nseSym: "FINNIFTY", kind: "index", marketSym: null, yahooSym: "NIFTY_FIN_SERVICE.NS", strikeStep: 50, lotSize: 65, baseIv: 14.6, fallbackSpot: 23950.0 },
    { key: "MIDCPNIFTY", label: "MIDCAP NIFTY", nseSym: "MIDCPNIFTY", kind: "index", marketSym: null, yahooSym: "NIFTY_MIDCAP_100.NS", strikeStep: 25, lotSize: 120, baseIv: 16.2, fallbackSpot: 12450.0 },
    { key: "RELIANCE", label: "RELIANCE (F&O)", nseSym: "RELIANCE", kind: "equity", marketSym: "RELIANCE", yahooSym: "RELIANCE.NS", strikeStep: 20, lotSize: 500, baseIv: 22.0, fallbackSpot: 1324.4 },
    { key: "TCS", label: "TCS (F&O)", nseSym: "TCS", kind: "equity", marketSym: "TCS", yahooSym: "TCS.NS", strikeStep: 50, lotSize: 175, baseIv: 20.5, fallbackSpot: 4128.75 },
    { key: "HDFCBANK", label: "HDFCBANK (F&O)", nseSym: "HDFCBANK", kind: "equity", marketSym: "HDFCBANK", yahooSym: "HDFCBANK.NS", strikeStep: 20, lotSize: 550, baseIv: 19.2, fallbackSpot: 1742.5 },
    { key: "INFY", label: "INFY (F&O)", nseSym: "INFY", kind: "equity", marketSym: "INFY", yahooSym: "INFY.NS", strikeStep: 20, lotSize: 400, baseIv: 23.0, fallbackSpot: 1864.2 },
    { key: "TATAMOTORS", label: "TMPV (F&O)", nseSym: "TMPV", kind: "equity", marketSym: "TATAMOTORS", yahooSym: "TMPV.NS", strikeStep: 10, lotSize: 550, baseIv: 28.5, fallbackSpot: 896.3 },
    { key: "SBIN", label: "SBIN (F&O)", nseSym: "SBIN", kind: "equity", marketSym: "SBIN-BSE", yahooSym: "SBIN.NS", strikeStep: 10, lotSize: 750, baseIv: 24.0, fallbackSpot: 824.8 },
    { key: "BHARTIARTL", label: "BHARTIARTL (F&O)", nseSym: "BHARTIARTL", kind: "equity", marketSym: "BHARTIARTL-BSE", yahooSym: "BHARTIARTL.NS", strikeStep: 20, lotSize: 475, baseIv: 21.5, fallbackSpot: 1654.1 },
  ];

  const ocState = {
    isOpen: false,
    underlyingKey: "NIFTY",
    selectedExpiry: null,
    strikeRadius: 5,
    viewMode: "oi", // "oi" | "greeks"
    isLoading: false,
    requestSeq: 0,
    snapshot: null,
    refreshTimer: null,
    spotCache: new Map(), // key -> { price, isLive, ts }
  };

  // Signals runtime
  let activeSignals = [];
  let binanceWs = null;
  let binanceConnected = false;

  function loadState() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        return {
          capital: typeof parsed.capital === "number" ? parsed.capital : DEFAULT_CAPITAL,
          realisedPnl: typeof parsed.realisedPnl === "number" ? parsed.realisedPnl : 0,
          positions: Array.isArray(parsed.positions) ? parsed.positions : [],
          orders: Array.isArray(parsed.orders) ? parsed.orders : [],
          journal: Array.isArray(parsed.journal) ? parsed.journal : [],
          capitalLedger: Array.isArray(parsed.capitalLedger) ? parsed.capitalLedger : [
            { id: "cap_init", type: "RESET", amount: DEFAULT_CAPITAL, balanceAfter: DEFAULT_CAPITAL, note: "Initial Paper Capital", time: Date.now() },
          ],
          signalRecords: Array.isArray(parsed.signalRecords) ? parsed.signalRecords : [],
          notificationsEnabled: Boolean(parsed.notificationsEnabled),
          signalNotificationsEnabled: parsed.signalNotificationsEnabled !== false,
          soundAlerts: Object.assign({}, DEFAULT_SOUND_ALERTS, parsed.soundAlerts || {}),
          broker: parsed.broker || { provider: "PUBLIC_FREE", apiKey: "", accessToken: "", connectedAt: null },
          theme: parsed.theme || "dark",
          chartLibrary: typeof parsed.chartLibrary === "string" ? parsed.chartLibrary : "native",
          traderRules: Object.assign({}, DEFAULT_TRADER_RULES, parsed.traderRules || {}),
          taxLots: Array.isArray(parsed.taxLots) ? parsed.taxLots : [],
          rebalanceTargets: parsed.rebalanceTargets && typeof parsed.rebalanceTargets === "object"
            ? parsed.rebalanceTargets : {},
          screenRules: Array.isArray(parsed.screenRules) && parsed.screenRules.length
            ? parsed.screenRules : DEFAULT_SCREEN_RULES.map(cloneScreenRule),
        };
      }
    } catch (_) { /* ignore corrupt storage */ }
    return {
      capital: DEFAULT_CAPITAL,
      realisedPnl: 0,
      positions: [],
      orders: [],
      journal: [],
      capitalLedger: [
        { id: "cap_init", type: "RESET", amount: DEFAULT_CAPITAL, balanceAfter: DEFAULT_CAPITAL, note: "Initial Paper Capital", time: Date.now() },
      ],
      signalRecords: [],
      notificationsEnabled: false,
      signalNotificationsEnabled: true,
      soundAlerts: Object.assign({}, DEFAULT_SOUND_ALERTS),
      broker: { provider: "PUBLIC_FREE", apiKey: "", accessToken: "", connectedAt: null },
      theme: "dark",
      chartLibrary: "native",
      traderRules: Object.assign({}, DEFAULT_TRADER_RULES),
      taxLots: [],
      rebalanceTargets: {},
      screenRules: DEFAULT_SCREEN_RULES.map(cloneScreenRule),
    };
  }

  // A rule's `value` is a number, a two-element range or a list, so a shallow
  // copy of the defaults would share the arrays between state and the defaults.
  function cloneScreenRule(r) {
    return Object.assign({}, r, { value: Array.isArray(r.value) ? r.value.slice() : r.value });
  }

  function saveState() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch (_) { /* storage quota fallback */ }
  }

  // =========================================================================
  // 3. UTILITIES, FORMATTERS & SAFE ESCAPING
  // =========================================================================
  function esc(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function fmtInr(val, showSign = false) {
    const abs = Math.abs(Number(val) || 0);
    const formatted = abs.toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    if (showSign) return (val >= 0 ? "+₹" : "-₹") + formatted;
    return (val < 0 ? "-₹" : "₹") + formatted;
  }

  function fmtPrice(val, currency = "₹") {
    const num = Number(val) || 0;
    const decimals = num >= 1000 ? 2 : num >= 1 ? 2 : 4;
    return currency + num.toLocaleString("en-IN", { minimumFractionDigits: decimals, maximumFractionDigits: decimals });
  }

  function fmtQtyLots(qty, lotSize) {
    const ls = Math.max(1, Number(lotSize) || 1);
    const lots = Math.max(1, Math.round(qty / ls));
    return `${qty} (${lots} lot${lots > 1 ? "s" : ""} × ${ls})`;
  }

  function roundTick(price, tick = 0.05) {
    return Math.max(tick, Math.round(price / tick) * tick);
  }

  function getIstParts(date = new Date()) {
    const utcMs = date.getTime() + date.getTimezoneOffset() * 60000;
    const ist = new Date(utcMs + 5.5 * 3600000);
    return {
      date: ist,
      day: ist.getDay(), // 0 Sun, 6 Sat
      hours: ist.getHours(),
      minutes: ist.getMinutes(),
      seconds: ist.getSeconds(),
      totalMinutes: ist.getHours() * 60 + ist.getMinutes(),
    };
  }

  function fmtIstTime(ts) {
    return new Date(ts).toLocaleTimeString("en-IN", {
      timeZone: "Asia/Kolkata",
      hour12: false,
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
    });
  }

  function fmtIstDateTime(ts) {
    return new Date(ts).toLocaleString("en-IN", {
      timeZone: "Asia/Kolkata",
      day: "2-digit",
      month: "short",
      hour: "2-digit",
      minute: "2-digit",
      hour12: false,
    });
  }

  function fmtIstShortAxis(ts, tf) {
    const d = new Date(ts);
    if (tf === "1D" || tf === "1W") {
      return d.toLocaleDateString("en-IN", { timeZone: "Asia/Kolkata", day: "2-digit", month: "short" });
    }
    if (tf === "1M" || tf === "3M") {
      return d.toLocaleDateString("en-IN", { timeZone: "Asia/Kolkata", month: "short", year: "2-digit" });
    }
    return d.toLocaleTimeString("en-IN", { timeZone: "Asia/Kolkata", hour: "2-digit", minute: "2-digit", hour12: false });
  }

  function genId(prefix) {
    return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 7)}`;
  }

  function showToast(msg, type = "info") {
    const container = document.getElementById("toastContainer");
    const el = document.createElement("div");
    el.className = `toast ${type}`;
    el.textContent = msg;
    container.appendChild(el);
    setTimeout(() => {
      el.style.opacity = "0";
      setTimeout(() => el.remove(), 220);
    }, 3800);
  }

  // Browser Notification helper
  function sendBrowserNotification(title, body, isSignal = false) {
    if (!state.notificationsEnabled) return;
    if (isSignal && !state.signalNotificationsEnabled) return;
    if (!("Notification" in window)) return;
    if (Notification.permission === "granted") {
      try {
        new Notification(title, { body, tag: isSignal ? "pp_signal" : "pp_trade" });
      } catch (_) { /* ignore blocked notification */ }
    }
  }

  // =========================================================================
  // 3B. WEB AUDIO API — PRICE VOLATILITY & INTRADAY BREAKOUT SOUND ALERTS
  // =========================================================================
  let ppAudioCtx = null;
  const volatilityTracker = new Map(); // symbol -> { seeded, samples: [{t,p}], lastAlertAt: {} }
  const recentSoundAlerts = [];

  const WEB_AUDIO_PATTERNS = {
    HIGH_BREAKOUT: {
      waveform: "triangle",
      notes: [
        { freq: 659.25, offsetMs: 0, durationMs: 85, gain: 0.72 },
        { freq: 880.0, offsetMs: 70, durationMs: 90, gain: 0.80 },
        { freq: 1318.51, offsetMs: 145, durationMs: 110, gain: 0.88 },
        { freq: 1567.98, offsetMs: 235, durationMs: 220, gain: 0.95 },
      ],
    },
    LOW_BREAKDOWN: {
      waveform: "sawtooth",
      notes: [
        { freq: 698.46, offsetMs: 0, durationMs: 90, gain: 0.65 },
        { freq: 523.25, offsetMs: 85, durationMs: 95, gain: 0.72 },
        { freq: 392.0, offsetMs: 175, durationMs: 110, gain: 0.78 },
        { freq: 311.13, offsetMs: 275, durationMs: 230, gain: 0.84 },
      ],
    },
    VOLATILITY_SPIKE: {
      waveform: "square",
      notes: [
        { freq: 880.0, offsetMs: 0, durationMs: 75, gain: 0.52 },
        { freq: 1174.66, offsetMs: 80, durationMs: 75, gain: 0.58 },
        { freq: 880.0, offsetMs: 165, durationMs: 75, gain: 0.52 },
        { freq: 1318.51, offsetMs: 245, durationMs: 160, gain: 0.65 },
      ],
    },
  };

  function ensureWebAudioContext() {
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtx) return null;
    if (!ppAudioCtx) {
      ppAudioCtx = new AudioCtx();
    }
    if (ppAudioCtx.state === "suspended" && typeof ppAudioCtx.resume === "function") {
      ppAudioCtx.resume().catch(() => {});
    }
    return ppAudioCtx;
  }

  function unlockWebAudioOnce() {
    ensureWebAudioContext();
  }
  window.addEventListener("pointerdown", unlockWebAudioOnce, { once: true, passive: true });
  window.addEventListener("keydown", unlockWebAudioOnce, { once: true, passive: true });

  function playWebAudioCue(kind, forcePreview = false) {
    const cfg = state.soundAlerts || DEFAULT_SOUND_ALERTS;
    if (!forcePreview && !cfg.enabled) return false;
    const vol = Math.max(0, Math.min(1, Number(cfg.volume) || 0));
    if (vol <= 0.005) return false;
    const pattern = WEB_AUDIO_PATTERNS[kind];
    if (!pattern) return false;

    const ctx = ensureWebAudioContext();
    if (!ctx) return false;

    try {
      const now = ctx.currentTime + 0.015;
      const masterGain = ctx.createGain();
      masterGain.gain.setValueAtTime(vol * 0.55, now);

      const filter = ctx.createBiquadFilter();
      filter.type = "lowpass";
      filter.frequency.setValueAtTime(
        pattern.waveform === "square" || pattern.waveform === "sawtooth" ? 2800 : 6500,
        now
      );
      filter.connect(masterGain);
      masterGain.connect(ctx.destination);

      pattern.notes.forEach((n) => {
        const start = now + n.offsetMs / 1000;
        const dur = Math.max(0.03, n.durationMs / 1000);
        const end = start + dur;
        const osc = ctx.createOscillator();
        const env = ctx.createGain();
        osc.type = pattern.waveform;
        osc.frequency.setValueAtTime(n.freq, start);
        env.gain.setValueAtTime(0.0001, start);
        env.gain.linearRampToValueAtTime(n.gain, start + Math.min(0.014, dur * 0.2));
        env.gain.exponentialRampToValueAtTime(0.0001, end);
        osc.connect(env);
        env.connect(filter);
        osc.start(start);
        osc.stop(end + 0.02);
      });
      return true;
    } catch (_) {
      return false;
    }
  }

  function renderSoundAlertLog() {
    const el = document.getElementById("soundAlertLog");
    if (!el) return;
    if (recentSoundAlerts.length === 0) {
      el.textContent = "Waiting for live LTP high/low breakout or volatility events…";
      return;
    }
    el.innerHTML = recentSoundAlerts
      .slice(0, 5)
      .map((a) => `<div>[${fmtIstTime(a.time)} IST] ${esc(a.text)}</div>`)
      .join("");
  }

  function recordAndFireSoundAlert(kind, symbol, title, body, toastType) {
    playWebAudioCue(kind, false);
    recentSoundAlerts.unshift({ time: Date.now(), kind, symbol, text: `${title} — ${body}` });
    if (recentSoundAlerts.length > 15) recentSoundAlerts.length = 15;
    renderSoundAlertLog();
    showToast(`${title}: ${body}`, toastType);
    sendBrowserNotification(title, body, true);
  }

  function evaluateBreakoutAndVolatilityAlerts(symbol, prevLtp, prevHigh, prevLow, price, inst) {
    const cfg = state.soundAlerts || DEFAULT_SOUND_ALERTS;
    const now = Date.now();
    let track = volatilityTracker.get(symbol);
    if (!track) {
      volatilityTracker.set(symbol, {
        seeded: true,
        samples: [{ t: now, p: price }],
        lastAlertAt: {},
      });
      return;
    }

    const cooldownMs = Math.max(5, Number(cfg.cooldownSec) || 45) * 1000;
    const canFire = (k) => !track.lastAlertAt[k] || (now - track.lastAlertAt[k]) >= cooldownMs;
    const eps = Math.max((inst.tickSize || 0.05) * 0.25, 1e-6);

    // 1. Intraday High Breakout
    if (cfg.enabled && cfg.highBreakout && Number.isFinite(prevHigh) && prevHigh > 0 &&
        price > prevHigh + eps && prevLtp <= prevHigh + eps && canFire("HIGH_BREAKOUT")) {
      track.lastAlertAt.HIGH_BREAKOUT = now;
      recordAndFireSoundAlert(
        "HIGH_BREAKOUT",
        symbol,
        `High Breakout: ${symbol}`,
        `LTP ${fmtPrice(price, inst.currency)} crossed intraday high ${fmtPrice(prevHigh, inst.currency)}`,
        "success"
      );
    }

    // 2. Intraday Low Breakdown
    if (cfg.enabled && cfg.lowBreakdown && Number.isFinite(prevLow) && prevLow > 0 &&
        price < prevLow - eps && prevLtp >= prevLow - eps && canFire("LOW_BREAKDOWN")) {
      track.lastAlertAt.LOW_BREAKDOWN = now;
      recordAndFireSoundAlert(
        "LOW_BREAKDOWN",
        symbol,
        `Low Breakdown: ${symbol}`,
        `LTP ${fmtPrice(price, inst.currency)} broke below intraday low ${fmtPrice(prevLow, inst.currency)}`,
        "warn"
      );
    }

    // 3. Price Volatility Spike (rolling 30s window)
    track.samples.push({ t: now, p: price });
    const cutoff = now - 30000;
    while (track.samples.length > 1 && track.samples[0].t < cutoff) {
      track.samples.shift();
    }
    const thresholdPct = Math.max(0.1, Number(cfg.volatilityThresholdPct) || 0.75);
    if (cfg.enabled && cfg.volatilitySpike && track.samples.length >= 2 && canFire("VOLATILITY_SPIKE")) {
      let maxAbsPct = 0;
      let signedPct = 0;
      for (let i = 0; i < track.samples.length; i++) {
        const base = track.samples[i].p;
        if (base <= 0) continue;
        const pct = ((price - base) / base) * 100;
        if (Math.abs(pct) > maxAbsPct) {
          maxAbsPct = Math.abs(pct);
          signedPct = pct;
        }
      }
      if (maxAbsPct >= thresholdPct) {
        track.lastAlertAt.VOLATILITY_SPIKE = now;
        const sign = signedPct >= 0 ? "+" : "";
        recordAndFireSoundAlert(
          "VOLATILITY_SPIKE",
          symbol,
          `Volatility Spike: ${symbol}`,
          `${sign}${signedPct.toFixed(2)}% rapid move @ ${fmtPrice(price, inst.currency)}`,
          signedPct >= 0 ? "success" : "error"
        );
      }
    }
  }

  // =========================================================================
  // 4. INDIA SESSION TIMING (15:15 EQ/FUT vs 15:40 OPTIONS) & CHARGES ENGINE
  // =========================================================================
  function getIntradaySquareOffInfo(inst) {
    if (!inst) return { label: "15:15 IST", closeMins: 15 * 60 + 15, window: "09:15–15:15 IST" };
    if (inst.segment === "CRYPTO") {
      return { label: "24×7 (No auto close)", closeMins: null, window: "24×7 Continuous" };
    }
    if (inst.segment === "MCX") {
      return { label: "23:25 IST", closeMins: 23 * 60 + 25, window: "09:00–23:30 IST" };
    }
    if (inst.type === "OPTIONS") {
      return { label: "15:40 IST (Options)", closeMins: 15 * 60 + 40, window: "09:15–15:40 IST (Options)" };
    }
    return { label: "15:15 IST (Eq/Fut)", closeMins: 15 * 60 + 15, window: "09:15–15:15 IST (Eq/Fut)" };
  }

  function isIntradaySquareOffDue(inst, now = new Date()) {
    if (!inst || inst.segment === "CRYPTO") return false;
    const p = getIstParts(now);
    if (p.day === 0 || p.day === 6) return false;
    const info = getIntradaySquareOffInfo(inst);
    if (info.closeMins == null) return false;
    return p.totalMinutes >= info.closeMins && p.totalMinutes < info.closeMins + 10;
  }

  function getInrMultiplier(inst) {
    return inst && inst.currency === "$" ? usdInrRate : 1;
  }

  function getLeverage(inst, product) {
    if (product === "INTRADAY") {
      if (inst.type === "OPTIONS") return 1;
      if (inst.type === "FUTURES") return 5;
      if (inst.segment === "CRYPTO") return 5;
      return 5;
    }
    return inst.type === "FUTURES" ? 3 : 1;
  }

  function calculateMarginRequired(inst, qty, price, product) {
    const notionalInr = qty * price * getInrMultiplier(inst);
    return notionalInr / getLeverage(inst, product);
  }

  // Indian & Crypto Itemized Brokerage + Statutory Taxes Calculator (in INR)
  function calculateOrderCharges(inst, side, qty, price, product) {
    const turnoverInr = qty * price * getInrMultiplier(inst);
    if (turnoverInr <= 0) {
      return { brokerage: 0, stt: 0, exchangeTxn: 0, sebi: 0, stampDuty: 0, gst: 0, total: 0 };
    }

    let brokerage = 0;
    let stt = 0;
    let exchangeTxn = 0;
    let sebi = 0;
    let stampDuty = 0;
    let gst = 0;

    if (inst.segment === "CRYPTO") {
      brokerage = turnoverInr * (inst.type === "FUTURES" ? 0.0005 : 0.001); // 0.05% perp / 0.1% spot
      exchangeTxn = turnoverInr * 0.0002;
      gst = (brokerage + exchangeTxn) * 0.18;
    } else if (inst.segment === "MCX") {
      brokerage = Math.min(20, turnoverInr * 0.0003);
      stt = side === "SELL" ? turnoverInr * 0.0001 : 0; // CTT 0.01% on sell
      exchangeTxn = turnoverInr * 0.000026;
      sebi = turnoverInr * 0.000001;
      stampDuty = side === "BUY" ? turnoverInr * 0.00002 : 0;
      gst = (brokerage + exchangeTxn + sebi) * 0.18;
    } else if (inst.type === "OPTIONS") {
      brokerage = 20; // Flat ₹20 per executed option order
      stt = side === "SELL" ? turnoverInr * 0.001 : 0; // 0.1% on sell premium
      exchangeTxn = turnoverInr * 0.0003503; // NSE Options txn charge
      sebi = turnoverInr * 0.000001;
      stampDuty = side === "BUY" ? turnoverInr * 0.00003 : 0;
      gst = (brokerage + exchangeTxn + sebi) * 0.18;
    } else if (inst.type === "FUTURES") {
      brokerage = Math.min(20, turnoverInr * 0.0003);
      stt = side === "SELL" ? turnoverInr * 0.0002 : 0; // 0.02% on sell
      exchangeTxn = turnoverInr * 0.0000173;
      sebi = turnoverInr * 0.000001;
      stampDuty = side === "BUY" ? turnoverInr * 0.00002 : 0;
      gst = (brokerage + exchangeTxn + sebi) * 0.18;
    } else {
      // NSE / BSE Equity
      if (product === "CARRY_FORWARD") {
        brokerage = 0; // Zero delivery brokerage standard
        stt = turnoverInr * 0.001; // 0.1% both sides
        stampDuty = side === "BUY" ? turnoverInr * 0.00015 : 0;
      } else {
        brokerage = Math.min(20, turnoverInr * 0.0003); // Flat ₹20 or 0.03%
        stt = side === "SELL" ? turnoverInr * 0.00025 : 0; // 0.025% sell side
        stampDuty = side === "BUY" ? turnoverInr * 0.00003 : 0;
      }
      exchangeTxn = turnoverInr * (inst.segment === "BSE" ? 0.0000375 : 0.0000297);
      sebi = turnoverInr * 0.000001;
      gst = (brokerage + exchangeTxn + sebi) * 0.18;
    }

    const total = brokerage + stt + exchangeTxn + sebi + stampDuty + gst;
    return { brokerage, stt, exchangeTxn, sebi, stampDuty, gst, total };
  }

  // Splits one executed order's charges across two legs (used when a single order both
  // closes a position and opens the opposite one). Pro-rata by quantity keeps the combined
  // total exactly equal to what that one order actually cost - recomputing each leg from
  // scratch would charge two brokerage minimums for a single fill.
  function scaleCharges(c, factor) {
    const x = c || { brokerage: 0, stt: 0, exchangeTxn: 0, sebi: 0, stampDuty: 0, gst: 0, total: 0 };
    return {
      brokerage: x.brokerage * factor,
      stt: x.stt * factor,
      exchangeTxn: x.exchangeTxn * factor,
      sebi: x.sebi * factor,
      stampDuty: x.stampDuty * factor,
      gst: x.gst * factor,
      total: x.total * factor,
    };
  }

  function sumCharges(a, b) {
    const x = a || { brokerage: 0, stt: 0, exchangeTxn: 0, sebi: 0, stampDuty: 0, gst: 0, total: 0 };
    const y = b || { brokerage: 0, stt: 0, exchangeTxn: 0, sebi: 0, stampDuty: 0, gst: 0, total: 0 };
    return {
      brokerage: x.brokerage + y.brokerage,
      stt: x.stt + y.stt,
      exchangeTxn: x.exchangeTxn + y.exchangeTxn,
      sebi: x.sebi + y.sebi,
      stampDuty: x.stampDuty + y.stampDuty,
      gst: x.gst + y.gst,
      total: x.total + y.total,
    };
  }

  // =========================================================================
  // 5. LIVE PUBLIC DATA FEEDS (BINANCE WS + BINANCE REST + YAHOO NSE/BSE/MCX)
  // =========================================================================
  const CORS_RELAYS = [
    (url) => `https://corsproxy.io/?url=${encodeURIComponent(url)}`,
    (url) => `https://api.allorigins.win/raw?url=${encodeURIComponent(url)}`,
    (url) => `https://api.codetabs.com/v1/proxy?quest=${encodeURIComponent(url)}`,
  ];

  async function fetchJsonWithCorsRelay(targetUrl, timeoutMs = 8000) {
    for (let attempt = 0; attempt < CORS_RELAYS.length; attempt++) {
      const idx = (activeRelayIndex + attempt) % CORS_RELAYS.length;
      const proxied = CORS_RELAYS[idx](targetUrl);
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), timeoutMs);
      try {
        const res = await fetch(proxied, { signal: ctrl.signal, cache: "no-store" });
        clearTimeout(timer);
        if (!res.ok) continue;
        const json = await res.json();
        if (json) {
          activeRelayIndex = idx;
          return json;
        }
      } catch (_) {
        clearTimeout(timer);
      }
    }
    return null;
  }

  function applyPriceUpdate(symbol, newLtp, meta = {}) {
    const inst = market.get(symbol);
    if (!inst || !Number.isFinite(newLtp) || newLtp <= 0) return;

    const prevLtp = inst.ltp;
    const prevHigh = inst.high;
    const prevLow = inst.low;
    const price = roundTick(newLtp, inst.tickSize);
    evaluateBreakoutAndVolatilityAlerts(symbol, prevLtp, prevHigh, prevLow, price, inst);
    inst.ltp = price;
    if (Number.isFinite(meta.prevClose) && meta.prevClose > 0) inst.prevClose = meta.prevClose;
    if (Number.isFinite(meta.high) && meta.high > 0) inst.high = Math.max(meta.high, price);
    else inst.high = Math.max(inst.high || price, price);
    if (Number.isFinite(meta.low) && meta.low > 0) inst.low = Math.min(meta.low, price);
    else inst.low = Math.min(inst.low || price, price);
    if (meta.isLive) {
      inst.isLive = true;
      inst.source = meta.source || "Live Public";
    }
    inst.lastUpdated = Date.now();

    // Update live candles for currently cached timeframes
    Object.keys(TF_SECONDS).forEach((tf) => {
      const key = `${symbol}_${tf}`;
      const list = candlesByKey.get(key);
      if (list && list.length > 0) {
        updateCandleWithTick(list, price, tf, sessionFor(inst));
      }
    });

    // Propagate spot updates to derived F&O instruments (NIFTY/BANKNIFTY Fut & Opts)
    if (symbol === "NIFTY50" || symbol === "BANKNIFTY") {
      syncDerivedFnoFromSpot(symbol, inst);
    }
  }

  function syncDerivedFnoFromSpot(spotSym, spotInst) {
    market.forEach((child) => {
      if (child.underlyingSym !== spotSym) return;
      if (angelPriced(child)) return; // real contract quotes from Angel One
      let derivedPrice = child.ltp;
      if (child.type === "FUTURES") {
        derivedPrice = spotInst.ltp + (child.basisPoints || 60);
        const derivedPrev = spotInst.prevClose + (child.basisPoints || 60);
        applyPriceUpdate(child.symbol, derivedPrice, {
          prevClose: derivedPrev,
          isLive: spotInst.isLive,
          source: spotInst.isLive ? "Live Spot-Anchored" : "Simulated",
        });
      } else if (child.type === "OPTIONS") {
        const intrinsic = child.optionType === "CE"
          ? Math.max(0, spotInst.ltp - child.strike)
          : Math.max(0, child.strike - spotInst.ltp);
        const prevIntrinsic = child.optionType === "CE"
          ? Math.max(0, spotInst.prevClose - child.strike)
          : Math.max(0, child.strike - spotInst.prevClose);
        const timeVal = spotSym === "NIFTY50" ? 168 : 345;
        const distDecay = Math.exp(-Math.abs(spotInst.ltp - child.strike) / (spotSym === "NIFTY50" ? 550 : 1200));
        derivedPrice = Math.max(5, intrinsic + timeVal * distDecay);
        const prevDistDecay = Math.exp(-Math.abs(spotInst.prevClose - child.strike) / (spotSym === "NIFTY50" ? 550 : 1200));
        const derivedPrev = Math.max(5, prevIntrinsic + timeVal * prevDistDecay);
        applyPriceUpdate(child.symbol, derivedPrice, {
          prevClose: derivedPrev,
          isLive: spotInst.isLive,
          source: spotInst.isLive ? "Live Spot-Anchored" : "Simulated",
        });
      }
    });
  }

  // A) Binance Live WebSocket (Crypto Spot + Perps)
  function startBinanceWebSocket() {
    try {
      if (binanceWs) {
        try { binanceWs.close(); } catch (_) {}
      }
      const streams = "btcusdt@ticker/ethusdt@ticker/solusdt@ticker";
      binanceWs = new WebSocket(`wss://data-stream.binance.vision/stream?streams=${streams}`);
      binanceWs.onopen = () => {
        binanceConnected = true;
        updateFeedStatusPill();
      };
      binanceWs.onmessage = (evt) => {
        try {
          const msg = JSON.parse(evt.data);
          const d = msg && msg.data;
          if (!d || !d.s) return;
          const bSym = d.s.toUpperCase();
          const last = parseFloat(d.c);
          const open = parseFloat(d.o);
          const high = parseFloat(d.h);
          const low = parseFloat(d.l);
          if (!Number.isFinite(last) || last <= 0) return;

          market.forEach((inst) => {
            if (inst.binanceSym === bSym) {
              const mult = 1 + (inst.basisPct || 0);
              applyPriceUpdate(inst.symbol, last * mult, {
                prevClose: Number.isFinite(open) ? open * mult : undefined,
                high: Number.isFinite(high) ? high * mult : undefined,
                low: Number.isFinite(low) ? low * mult : undefined,
                isLive: true,
                source: "Binance Live WS",
              });
            }
          });
        } catch (_) {}
      };
      binanceWs.onclose = () => {
        binanceConnected = false;
        updateFeedStatusPill();
        setTimeout(startBinanceWebSocket, 7000);
      };
      binanceWs.onerror = () => {
        binanceConnected = false;
      };
    } catch (_) {
      binanceConnected = false;
    }
  }

  // B) Binance Public REST Fallback & Fast Refresh (CORS-open natively, zero proxy needed!)
  async function pollBinanceRest() {
    try {
      const syms = encodeURIComponent(JSON.stringify(["BTCUSDT", "ETHUSDT", "SOLUSDT"]));
      const res = await fetch(`https://data-api.binance.vision/api/v3/ticker/24hr?symbols=${syms}`, { cache: "no-store" });
      if (!res.ok) return;
      const arr = await res.json();
      if (!Array.isArray(arr)) return;
      arr.forEach((item) => {
        const bSym = String(item.symbol || "").toUpperCase();
        const last = parseFloat(item.lastPrice);
        const open = parseFloat(item.openPrice);
        const high = parseFloat(item.highPrice);
        const low = parseFloat(item.lowPrice);
        if (!Number.isFinite(last) || last <= 0) return;
        market.forEach((inst) => {
          if (inst.binanceSym === bSym) {
            const mult = 1 + (inst.basisPct || 0);
            applyPriceUpdate(inst.symbol, last * mult, {
              prevClose: Number.isFinite(open) ? open * mult : undefined,
              high: Number.isFinite(high) ? high * mult : undefined,
              low: Number.isFinite(low) ? low * mult : undefined,
              isLive: true,
              source: binanceConnected ? "Binance Live" : "Binance REST Live",
            });
          }
        });
      });
      updateFeedStatusPill();
    } catch (_) {}
  }

  // C) Live USD/INR FX + NSE / BSE / MCX via Yahoo Finance v8 Public Chart API
  function convertMcxToInr(usdPrice, convType) {
    if (!Number.isFinite(usdPrice) || usdPrice <= 0) return usdPrice;
    if (convType === "GOLD_10G") return usdPrice * TROY_OZ_TO_10G * usdInrRate * 1.06; // import duty + local premium
    if (convType === "SILVER_1KG") return usdPrice * TROY_OZ_TO_1KG * usdInrRate * 1.06;
    if (convType === "CRUDE_BBL") return usdPrice * usdInrRate;
    if (convType === "NATGAS") return usdPrice * usdInrRate;
    return usdPrice * usdInrRate;
  }

  async function fetchYahooQuote(yahooSym) {
    const url = `https://query1.finance.yahoo.com/v8/finance/chart/${encodeURIComponent(yahooSym)}?interval=5m&range=1d`;
    const json = await fetchJsonWithCorsRelay(url, 8500);
    const result = json && json.chart && json.chart.result && json.chart.result[0];
    if (!result || !result.meta) return null;
    const meta = result.meta;
    const price = Number(meta.regularMarketPrice);
    if (!Number.isFinite(price) || price <= 0) return null;
    const prevClose = Number(meta.chartPreviousClose || meta.previousClose || price);
    const high = Number(meta.regularMarketDayHigh || price);
    const low = Number(meta.regularMarketDayLow || price);
    return { price, prevClose, high, low, result };
  }

  let isPollingYahoo = false;
  let isPollingAngel = false;

  /** NSE and BSE quotes from Angel One while logged in; one request covers every instrument. */
  async function pollAngelQuotes() {
    if (!angelLive() || isPollingAngel) return;
    isPollingAngel = true;
    try {
      const refs = [];
      market.forEach((inst) => {
        const ref = angelRef(inst);
        if (ref) refs.push({ inst, ref });
      });
      const q = await Angel.quotes(refs.map((x) => x.ref));
      refs.forEach(({ inst, ref }) => {
        const quote = q.get(`${ref.exchange}:${ref.symbol}`);
        if (!quote) return;
        applyPriceUpdate(inst.symbol, quote.price, {
          prevClose: quote.prevClose > 0 ? quote.prevClose : undefined,
          high: quote.high > 0 ? quote.high : undefined,
          low: quote.low > 0 ? quote.low : undefined,
          isLive: true,
          source: `Angel One ${ref.exchange}`,
        });
      });
      // The listed contract's own name, tick and (for NFO) lot. MCX keeps its price multiplier:
      // Angel One's MCX lot is the contract quantity (100 g for GOLDM), not the per-point value.
      for (const { inst, ref } of refs) {
        if (!/^(FUT|OPT):/.test(ref.symbol)) continue;
        const c = await Angel.contract(ref.exchange, ref.symbol);
        if (!c) continue;
        inst.name = `${c.tradingsymbol} (${ref.exchange})`;
        if (c.tick > 0) inst.tickSize = c.tick;
        if (ref.exchange === "NFO" && c.lot > 0) inst.lotSize = c.lot;
      }
      updateFeedStatusPill();
    } catch (e) {
      console.warn("Angel One quotes:", e && e.message);
    } finally {
      isPollingAngel = false;
    }
  }

  async function pollPublicIndiaAndMcxQuotes(showToastOnComplete = false) {
    if (isPollingYahoo) return;
    isPollingYahoo = true;
    let updatedCount = 0;

    try {
      // 1. Update live USD/INR first for accurate MCX INR conversion
      const fx = await fetchYahooQuote("INR=X");
      if (fx && fx.price > 50 && fx.price < 150) {
        usdInrRate = fx.price;
      }

      // 2. Fetch all instruments with yahooSym in controlled batches of 4
      const yahooInsts = Array.from(market.values())
        .filter((i) => Boolean(i.yahooSym))
        .filter((i) => !angelPriced(i));
      for (let i = 0; i < yahooInsts.length; i += 4) {
        const batch = yahooInsts.slice(i, i + 4);
        await Promise.all(
          batch.map(async (inst) => {
            const q = await fetchYahooQuote(inst.yahooSym);
            if (!q) return;
            const conv = inst.mcxConv;
            const ltp = conv ? convertMcxToInr(q.price, conv) : q.price;
            const prev = conv ? convertMcxToInr(q.prevClose, conv) : q.prevClose;
            const hi = conv ? convertMcxToInr(q.high, conv) : q.high;
            const lo = conv ? convertMcxToInr(q.low, conv) : q.low;

            applyPriceUpdate(inst.symbol, ltp, {
              prevClose: prev,
              high: hi,
              low: lo,
              isLive: true,
              source: inst.segment === "MCX" ? "Live MCX/FX" : `Live ${inst.segment}`,
            });
            updatedCount++;

            // Hydrate 5m chart candles from the same Yahoo response if available
            const c5 = extractYahooCandles(q.result, inst);
            if (c5.length >= 12) {
              candlesByKey.set(`${inst.symbol}_5m`, c5);
              liveHistoryFetched.add(`${inst.symbol}_5m`);
            }
          })
        );
      }

      updateFeedStatusPill();
      renderAllViews();
      if (showToastOnComplete) {
        const liveTotal = Array.from(market.values()).filter((x) => x.isLive).length;
        showToast(`Live feeds synced: ${liveTotal}/${market.size} instruments LIVE`, liveTotal > 0 ? "success" : "warn");
      }
    } finally {
      isPollingYahoo = false;
    }
  }

  function extractYahooCandles(result, inst, limit = 180) {
    if (!result || !Array.isArray(result.timestamp) || !result.indicators || !result.indicators.quote || !result.indicators.quote[0]) {
      return [];
    }
    const ts = result.timestamp;
    const q = result.indicators.quote[0];
    const conv = inst.mcxConv;
    const out = [];
    for (let i = 0; i < ts.length; i++) {
      let o = q.open && q.open[i];
      let h = q.high && q.high[i];
      let l = q.low && q.low[i];
      let c = q.close && q.close[i];
      const v = (q.volume && q.volume[i]) || 1000;
      if (!Number.isFinite(o) || !Number.isFinite(h) || !Number.isFinite(l) || !Number.isFinite(c)) continue;
      if (conv) {
        o = convertMcxToInr(o, conv);
        h = convertMcxToInr(h, conv);
        l = convertMcxToInr(l, conv);
        c = convertMcxToInr(c, conv);
      }
      out.push({
        time: ts[i] * 1000,
        open: roundTick(o, inst.tickSize),
        high: roundTick(h, inst.tickSize),
        low: roundTick(l, inst.tickSize),
        close: roundTick(c, inst.tickSize),
        volume: Math.max(1, v),
      });
    }
    return limit > 0 ? out.slice(-limit) : out;
  }

  /**
   * Real exchange history for [inst] on [tf] (Binance for crypto, Yahoo for NSE/BSE/MCX), or
   * null when it cannot be fetched. 75m, 125m and 3M are resampled from a finer series.
   */
  async function fetchHistoryCandles(inst, tf) {
    const resample = (list, session) => (RESAMPLED_TF.has(tf) && Zones ? Zones.resample(list, tf, session) : list);
    if (inst.binanceSym) {
      const bTf = BINANCE_TF[tf] || "5m";
      const limit = RESAMPLED_TF.has(tf) ? 1000 : 300;
      const res = await fetch(`https://data-api.binance.vision/api/v3/klines?symbol=${inst.binanceSym}&interval=${bTf}&limit=${limit}`, { cache: "no-store" });
      if (!res.ok) return null;
      const rows = await res.json();
      if (!Array.isArray(rows) || rows.length < 10) return null;
      const mult = 1 + (inst.basisPct || 0);
      return resample(rows.map((r) => ({
        time: Number(r[0]),
        open: roundTick(parseFloat(r[1]) * mult, inst.tickSize),
        high: roundTick(parseFloat(r[2]) * mult, inst.tickSize),
        low: roundTick(parseFloat(r[3]) * mult, inst.tickSize),
        close: roundTick(parseFloat(r[4]) * mult, inst.tickSize),
        volume: Math.max(1, parseFloat(r[5]) || 1),
      })), "24x7");
    }
    const ref = angelRef(inst);
    if (ref && angelLive()) {
      try {
        const candles = await Angel.candles(ref.exchange, ref.symbol, tf);
        if (candles.length > 10) return candles;
      } catch (e) {
        console.warn(`Angel One history for ${inst.symbol} ${tf}:`, e && e.message);
      }
    }
    const targetYahoo = inst.yahooSym || (inst.underlyingSym && market.get(inst.underlyingSym)?.yahooSym);
    if (!targetYahoo || !inst.yahooSym) return null;
    const cfg = YAHOO_TF[tf] || YAHOO_TF["5m"];
    const url = `https://query1.finance.yahoo.com/v8/finance/chart/${encodeURIComponent(targetYahoo)}?interval=${cfg.interval}&range=${cfg.range}`;
    const json = await fetchJsonWithCorsRelay(url, 9000);
    const result = json && json.chart && json.chart.result && json.chart.result[0];
    if (!result) return null;
    const candles = resample(extractYahooCandles(result, inst, 0), inst.segment === "MCX" ? "24x7" : "NSE");
    return candles.length > 10 ? candles : null;
  }

  // Fetch real chart candlesticks when user picks a symbol/timeframe
  async function loadRealCandlesForChart(symbol, tf) {
    const key = `${symbol}_${tf}`;
    if (liveHistoryFetched.has(key)) return;
    const inst = market.get(symbol);
    if (!inst) return;
    try {
      const candles = await fetchHistoryCandles(inst, tf);
      if (!candles) return;
      candlesByKey.set(key, candles.slice(-400));
      liveHistoryFetched.add(key);
      if (currentTab === "chart" && currentChartSymbol === symbol && currentTf === tf) drawChart();
    } catch (_) {}
  }

  // Fallback micro-tick ONLY for instruments not yet live (keeps UI responsive if offline)
  function runFallbackSimTicks() {
    market.forEach((inst) => {
      if (inst.isLive) return;
      if (inst.underlyingSym) return; // derived from spot
      const drift = (Math.random() - 0.498) * inst.volPct * inst.ltp;
      const next = Math.max(inst.tickSize * 5, inst.ltp + drift);
      applyPriceUpdate(inst.symbol, next, { isLive: false });
    });
  }

  function updateFeedStatusPill() {
    const el = document.getElementById("feedStatusPill");
    if (!el) return;
    const all = Array.from(market.values());
    const liveCount = all.filter((i) => i.isLive).length;
    const brokerTag = state.broker && state.broker.provider !== "PUBLIC_FREE" && state.broker.accessToken
      ? ` • ${state.broker.provider}`
      : "";
    if (liveCount > 0) {
      const india = angelLive() ? "Angel One NSE/BSE + MCX" : "NSE/BSE/MCX";
      el.textContent = `LIVE ${liveCount}/${all.length} quotes • Binance + ${india}${angelLive() ? "" : brokerTag}`;
      el.classList.add("live-ok");
    } else {
      el.textContent = `Connecting live public feeds… (fallback active)`;
      el.classList.remove("live-ok");
    }
  }

  // =========================================================================
  // 6. CANDLE ENGINE & TECHNICAL INDICATORS
  // =========================================================================
  function getCandles(symbol, tf = "5m") {
    const key = `${symbol}_${tf}`;
    if (!candlesByKey.has(key)) {
      const inst = market.get(symbol);
      candlesByKey.set(key, generateSeededCandles(inst, TF_SECONDS[tf] || 300, 140));
    }
    return candlesByKey.get(key);
  }

  function generateSeededCandles(inst, stepSec, count) {
    const base = inst ? inst.ltp : 100;
    const vol = inst ? inst.volPct * 2.2 : 0.002;
    const nowSec = Math.floor(Date.now() / 1000 / stepSec) * stepSec;
    const arr = [];
    let price = base * (0.985 + Math.random() * 0.02);

    for (let i = count - 1; i >= 0; i--) {
      const t = (nowSec - i * stepSec) * 1000;
      const open = price;
      const pullToLtp = i < 15 ? (base - open) * 0.16 : 0;
      const move = (Math.random() - 0.49) * vol * open + pullToLtp;
      const close = roundTick(Math.max(inst.tickSize * 5, open + move), inst.tickSize);
      const wickHi = Math.abs(Math.random() * vol * 0.7 * open);
      const wickLo = Math.abs(Math.random() * vol * 0.7 * open);
      const high = roundTick(Math.max(open, close) + wickHi, inst.tickSize);
      const low = roundTick(Math.max(inst.tickSize, Math.min(open, close) - wickLo), inst.tickSize);
      arr.push({
        time: t,
        open: roundTick(open, inst.tickSize),
        high,
        low,
        close,
        volume: Math.round(800 + Math.random() * 6500),
      });
      price = close;
    }
    if (arr.length > 0 && inst) {
      arr[arr.length - 1].close = inst.ltp;
      arr[arr.length - 1].high = Math.max(arr[arr.length - 1].high, inst.ltp);
      arr[arr.length - 1].low = Math.min(arr[arr.length - 1].low, inst.ltp);
    }
    return arr;
  }

  /**
   * Folds a tick into the bar it belongs to. Bars follow the session (09:15 open, Monday weeks,
   * calendar months), so a live tick lands in the same bar the exchange history drew instead
   * of opening a stray bar at an epoch boundary.
   */
  function updateCandleWithTick(candles, price, tf, session) {
    const stepSec = TF_SECONDS[tf] || 300;
    const bucketOf = (ms) => (Zones ? Zones.bucketStart(ms, tf, session) : Math.floor(ms / 1000 / stepSec) * stepSec * 1000);
    const nowBucket = bucketOf(Date.now());
    const last = candles[candles.length - 1];
    if (last && bucketOf(last.time) === nowBucket) {
      last.close = price;
      if (price > last.high) last.high = price;
      if (price < last.low) last.low = price;
      last.volume += 45;
    } else {
      const open = last ? last.close : price;
      candles.push({
        time: nowBucket,
        open,
        high: Math.max(open, price),
        low: Math.min(open, price),
        close: price,
        volume: 120,
      });
      if (candles.length > 220) candles.shift();
    }
  }

  function calcEmaSeries(candles, period) {
    const out = new Array(candles.length).fill(null);
    if (candles.length < period) return out;
    const k = 2 / (period + 1);
    let ema = candles.slice(0, period).reduce((s, c) => s + c.close, 0) / period;
    out[period - 1] = ema;
    for (let i = period; i < candles.length; i++) {
      ema = candles[i].close * k + ema * (1 - k);
      out[i] = ema;
    }
    return out;
  }

  function calcVwapSeries(candles) {
    let cumPv = 0;
    let cumVol = 0;
    return candles.map((c) => {
      const typical = (c.high + c.low + c.close) / 3;
      const vol = Math.max(1, c.volume || 1);
      cumPv += typical * vol;
      cumVol += vol;
      return cumPv / cumVol;
    });
  }

  function calcRsi(candles, period = 14) {
    if (candles.length <= period) return 50;
    let gains = 0;
    let losses = 0;
    for (let i = candles.length - period; i < candles.length; i++) {
      const diff = candles[i].close - candles[i - 1].close;
      if (diff >= 0) gains += diff;
      else losses -= diff;
    }
    if (losses === 0) return 100;
    const rs = (gains / period) / (losses / period);
    return 100 - 100 / (1 + rs);
  }

  function calcAtr(candles, period = 14) {
    if (candles.length <= period) return 1;
    let sum = 0;
    for (let i = candles.length - period; i < candles.length; i++) {
      const c = candles[i];
      const prev = candles[i - 1];
      const tr = Math.max(c.high - c.low, Math.abs(c.high - prev.close), Math.abs(c.low - prev.close));
      sum += tr;
    }
    return sum / period;
  }

  // =========================================================================
  // 7. SIGNAL ENGINE (MULTI-STRATEGY + BTST/STBT + AUTO-REMOVAL & ACCURACY)
  // =========================================================================
  function scanSignals(notifyNew = false) {
    const existingByKey = new Map(activeSignals.map((s) => [`${s.symbol}_${s.strategy}`, s]));
    const nextSignals = [];

    market.forEach((inst) => {
      const candles = getCandles(inst.symbol, "5m");
      if (candles.length < 55) return;

      const ema9 = calcEmaSeries(candles, 9);
      const ema21 = calcEmaSeries(candles, 21);
      const ema50 = calcEmaSeries(candles, 50);
      const vwap = calcVwapSeries(candles);
      const rsi = calcRsi(candles, 14);
      const atr = Math.max(calcAtr(candles, 14), inst.ltp * 0.0025);

      const last = candles.length - 1;
      const e9 = ema9[last];
      const e21 = ema21[last];
      const e50 = ema50[last];
      const vw = vwap[last];
      const price = inst.ltp;

      // 1) Intraday Momentum / Trend Signal
      let dir = null;
      let score = 50;
      const reasons = [];
      if (e9 > e21 && price > vw && rsi >= 51 && rsi <= 74) {
        dir = "LONG";
        score = 68 + (e21 > e50 ? 14 : 5) + (rsi > 56 && rsi < 68 ? 8 : 0);
        reasons.push("EMA 9 > EMA 21", "Price > VWAP", `RSI ${rsi.toFixed(1)}`);
        if (e21 > e50) reasons.push("HTF Bullish Align");
      } else if (e9 < e21 && price < vw && rsi <= 49 && rsi >= 26) {
        dir = "SHORT";
        score = 68 + (e21 < e50 ? 14 : 5) + (rsi < 44 && rsi > 32 ? 8 : 0);
        reasons.push("EMA 9 < EMA 21", "Price < VWAP", `RSI ${rsi.toFixed(1)}`);
        if (e21 < e50) reasons.push("HTF Bearish Align");
      }

      if (dir) {
        const key = `${inst.symbol}_TREND`;
        const prev = existingByKey.get(key);
        if (prev && prev.direction === dir) {
          nextSignals.push(prev);
        } else {
          const slDist = atr * 1.15;
          const sig = {
            id: genId("sig"),
            symbol: inst.symbol,
            name: inst.name,
            segment: inst.segment,
            category: inst.category,
            lotSize: inst.lotSize,
            strategy: "EMA+VWAP Trend",
            isBtst: false,
            direction: dir,
            confidence: Math.min(95, Math.round(score)),
            entry: roundTick(price, inst.tickSize),
            sl: roundTick(dir === "LONG" ? price - slDist : price + slDist, inst.tickSize),
            t1: roundTick(dir === "LONG" ? price + slDist * 1.4 : price - slDist * 1.4, inst.tickSize),
            t2: roundTick(dir === "LONG" ? price + slDist * 2.5 : price - slDist * 2.5, inst.tickSize),
            reasons,
            createdAt: Date.now(),
            expiresAt: Date.now() + 90 * 60 * 1000, // 90m validity
          };
          nextSignals.push(sig);
          if (notifyNew) {
            sendBrowserNotification(`Signal: ${sig.direction} ${sig.symbol}`, `Entry ${fmtPrice(sig.entry, inst.currency)} | T1 ${fmtPrice(sig.t1, inst.currency)} | SL ${fmtPrice(sig.sl, inst.currency)}`, true);
          }
        }
      }

      // 2) BTST / STBT Overnight Strategy (Multi-Factor Close-Near-Extreme + Trend + Volume Momentum)
      const dayRange = Math.max(inst.high - inst.low, inst.tickSize * 5);
      const posInRange = (price - inst.low) / dayRange;
      const dayChgPct = inst.prevClose > 0 ? ((price - inst.prevClose) / inst.prevClose) * 100 : 0;

      let btstDir = null;
      const btstReasons = [];
      if (posInRange >= 0.72 && e9 > e21 && price > e50 && rsi >= 54 && rsi <= 76 && dayChgPct >= 0.15) {
        btstDir = "LONG";
        btstReasons.push("BTST Overnight Setup", `Close Near High (${Math.round(posInRange * 100)}%)`, "Above EMA 21 & 50", `Day +${dayChgPct.toFixed(2)}%`);
      } else if (posInRange <= 0.28 && e9 < e21 && price < e50 && rsi <= 46 && rsi >= 24 && dayChgPct <= -0.15) {
        btstDir = "SHORT";
        btstReasons.push("STBT Overnight Setup", `Close Near Low (${Math.round(posInRange * 100)}%)`, "Below EMA 21 & 50", `Day ${dayChgPct.toFixed(2)}%`);
      }

      if (btstDir) {
        const key = `${inst.symbol}_BTST_STBT`;
        const prev = existingByKey.get(key);
        if (prev && prev.direction === btstDir) {
          nextSignals.push(prev);
        } else {
          const swingRisk = atr * 1.65;
          const btstSig = {
            id: genId("btst"),
            symbol: inst.symbol,
            name: inst.name,
            segment: inst.segment,
            category: inst.category,
            lotSize: inst.lotSize,
            strategy: btstDir === "LONG" ? "BTST" : "STBT",
            isBtst: true,
            direction: btstDir,
            confidence: Math.min(96, Math.round(74 + Math.abs(dayChgPct) * 6)),
            entry: roundTick(price, inst.tickSize),
            sl: roundTick(btstDir === "LONG" ? price - swingRisk : price + swingRisk, inst.tickSize),
            t1: roundTick(btstDir === "LONG" ? price + swingRisk * 1.5 : price - swingRisk * 1.5, inst.tickSize),
            t2: roundTick(btstDir === "LONG" ? price + swingRisk * 2.8 : price - swingRisk * 2.8, inst.tickSize),
            reasons: btstReasons,
            createdAt: Date.now(),
            expiresAt: Date.now() + 18 * 3600 * 1000, // Overnight validity
          };
          nextSignals.push(btstSig);
          if (notifyNew) {
            sendBrowserNotification(`${btstSig.strategy} Signal: ${btstSig.symbol}`, `Overnight ${btstSig.direction} @ ${fmtPrice(btstSig.entry, inst.currency)} | T1 ${fmtPrice(btstSig.t1, inst.currency)}`, true);
          }
        }
      }
    });

    const now = Date.now();
    const zoneLive = Array.from(zoneSignals.values()).filter((z) => z.expiresAt > now && !resolvedZoneSignalIds.has(z.id));
    activeSignals = nextSignals.concat(zoneLive).sort((a, b) => b.confidence - a.confidence);
    evaluateSignalOutcomes();
  }

  // ---------------------------------------------------------------------------------------------
  // D/S Zone retest and MTFA setup signals (shared/zones.js). They need 15m, 75m and daily history,
  // so they run in their own background loop, only on real exchange history: Binance for crypto,
  // Angel One for NSE/BSE while logged in. Never on the simulator's seeded candles.
  // ---------------------------------------------------------------------------------------------
  const zoneSignals = new Map(); // `${symbol}_${kind}` → signal
  const resolvedZoneSignalIds = new Set();
  const zoneHistory = new Map(); // `${symbol}_${tf}` → { at, candles }
  const ZONE_TTL_MS = { "15m": 5 * 60000, "75m": 15 * 60000, "1D": 60 * 60000 };
  const ZONE_TF_MS = { "15m": 15 * 60000, "75m": 75 * 60000, "1D": 86400000 };
  const ZONE_SIGNAL_LIFE_MS = { "15m": 3 * 3600000, "75m": 24 * 3600000, "1D": 5 * 86400000 };
  let zoneScanBusy = false;

  /** Closed bars only: a retest "on the last candle" must not be half a candle. */
  async function zoneFrame(inst, tf) {
    const key = `${inst.symbol}_${tf}`;
    const cached = zoneHistory.get(key);
    if (cached && Date.now() - cached.at < ZONE_TTL_MS[tf]) return cached.candles;
    let candles = null;
    try {
      candles = await fetchHistoryCandles(inst, tf);
    } catch (_) {}
    if (candles) {
      const now = Date.now();
      candles = candles.filter((c) => c.time + ZONE_TF_MS[tf] <= now);
    }
    zoneHistory.set(key, { at: Date.now(), candles });
    return candles;
  }

  function upsertZoneSignal(inst, kind, s) {
    if (!s) return; // an existing signal stays until it hits a level or expires
    const key = `${inst.symbol}_${kind}`;
    const id = `${kind.toLowerCase()}_${inst.symbol}_${s.tf}_${s.zoneStart}_${s.direction}`;
    if (resolvedZoneSignalIds.has(id)) return;
    const prev = zoneSignals.get(key);
    if (prev && prev.id === id) return;
    const tick = inst.tickSize;
    const sig = {
      id,
      symbol: inst.symbol,
      name: inst.name,
      segment: inst.segment,
      category: inst.category,
      lotSize: inst.lotSize,
      strategy: kind === "DSZONE" ? "D/S Zone Retest" : `MTFA ${s.preset} Setup`,
      isBtst: false,
      zoneKind: kind,
      direction: s.direction,
      confidence: s.confidence === "HIGH" ? 85 : 72,
      entry: roundTick(s.entry, tick),
      sl: roundTick(s.stop, tick),
      t1: roundTick(s.t1, tick),
      t2: roundTick(s.t2, tick),
      reasons: s.reasons,
      createdAt: Date.now(),
      expiresAt: Date.now() + (ZONE_SIGNAL_LIFE_MS[s.tf] || 3 * 3600000),
    };
    zoneSignals.set(key, sig);
    activeSignals = activeSignals
      .filter((x) => !(x.zoneKind === kind && x.symbol === inst.symbol))
      .concat([sig])
      .sort((a, b) => b.confidence - a.confidence);
    showToast(`${sig.strategy}: ${sig.direction} ${sig.symbol} @ ${fmtPrice(sig.entry, inst.currency)}`, "info");
    sendBrowserNotification(`${sig.strategy}: ${sig.direction} ${sig.symbol}`,
      `Entry ${fmtPrice(sig.entry, inst.currency)} | T1 ${fmtPrice(sig.t1, inst.currency)} | SL ${fmtPrice(sig.sl, inst.currency)}`, true);
    if (currentTab === "signals") renderSignals();
  }

  async function scanZoneSignals() {
    if (!Zones || zoneScanBusy) return;
    zoneScanBusy = true;
    try {
      for (const inst of market.values()) {
        // Indian instruments only through Angel One: the public relays rarely answer, and each
        // failure costs a timeout. Derived F&O (no listed contract) never qualifies.
        if (!(inst.binanceSym || (angelRef(inst) && angelPriced(inst)))) continue;
        const d1 = await zoneFrame(inst, "1D");
        const m75 = d1 ? await zoneFrame(inst, "75m") : null;
        const m15 = m75 ? await zoneFrame(inst, "15m") : null;
        if (!d1 || !m75 || !m15) continue;
        const session = sessionFor(inst);
        const w1 = Zones.resample(d1, "1W", session);
        const mn = Zones.resample(d1, "1M", session);
        const dit = { htf: d1, itf: m75, ltf: m15 };
        const wit = { htf: w1, itf: d1, ltf: m75 };
        const mit = { htf: mn, itf: w1, ltf: d1 };
        const ltp = inst.ltp;
        upsertZoneSignal(inst, "DSZONE", Zones.zoneRetestSignal([
          { tf: "15m", preset: "DIT", frames: dit },
          { tf: "75m", preset: "WIT", frames: wit },
          { tf: "1D", preset: "MIT", frames: mit },
        ], ltp));
        upsertZoneSignal(inst, "MTFA", Zones.mtfaSetupSignal([
          { preset: "DIT", frames: dit },
          { preset: "WIT", frames: wit },
          { preset: "MIT", frames: mit },
        ], ltp));
      }
    } catch (e) {
      console.warn("Zone signal scan:", e && e.message);
    } finally {
      zoneScanBusy = false;
    }
  }

  // Live monitor: Remove active signals immediately upon SL / Target hit or Expiry, and track accuracy
  function evaluateSignalOutcomes() {
    const now = Date.now();
    let changed = false;

    const remaining = [];
    for (const sig of activeSignals) {
      const inst = market.get(sig.symbol);
      if (!inst) {
        remaining.push(sig);
        continue;
      }
      const ltp = inst.ltp;
      let outcome = null;

      if (sig.direction === "LONG") {
        if (ltp <= sig.sl) outcome = "HIT_SL";
        else if (ltp >= sig.t2) outcome = "HIT_T2";
        else if (ltp >= sig.t1) outcome = "HIT_T1";
      } else {
        if (ltp >= sig.sl) outcome = "HIT_SL";
        else if (ltp <= sig.t2) outcome = "HIT_T2";
        else if (ltp <= sig.t1) outcome = "HIT_T1";
      }

      if (!outcome && now >= sig.expiresAt) {
        outcome = "EXPIRED";
      }

      if (outcome) {
        if (sig.zoneKind) {
          resolvedZoneSignalIds.add(sig.id);
          zoneSignals.delete(`${sig.symbol}_${sig.zoneKind}`);
        }
        const record = {
          id: sig.id,
          symbol: sig.symbol,
          category: sig.category,
          strategy: sig.strategy,
          isBtst: sig.isBtst,
          direction: sig.direction,
          entry: sig.entry,
          sl: sig.sl,
          t1: sig.t1,
          t2: sig.t2,
          closePrice: ltp,
          outcome,
          closedAt: now,
        };
        state.signalRecords.unshift(record);
        if (state.signalRecords.length > 250) state.signalRecords.pop();
        changed = true;

        const label = outcome === "HIT_T2" ? "Target 2 Hit 🎯" : outcome === "HIT_T1" ? "Target 1 Hit ✅" : outcome === "HIT_SL" ? "Stop Loss Hit 🛑" : "Signal Expired ⏱";
        showToast(`${sig.symbol} (${sig.strategy}): ${label} — removed from Active`, outcome === "HIT_SL" ? "error" : outcome === "EXPIRED" ? "warn" : "success");
        sendBrowserNotification(`${sig.symbol} — ${label}`, `${sig.strategy} ${sig.direction} closed @ ${fmtPrice(ltp, inst.currency)}`, true);
      } else {
        remaining.push(sig);
      }
    }

    // Upgrade recent HIT_T1 records to HIT_T2 if price extends to Target 2 within 2 hours
    for (const rec of state.signalRecords) {
      if (rec.outcome !== "HIT_T1" || now - rec.closedAt > 2 * 3600 * 1000) continue;
      const inst = market.get(rec.symbol);
      if (!inst) continue;
      const hitT2 = rec.direction === "LONG" ? inst.ltp >= rec.t2 : inst.ltp <= rec.t2;
      if (hitT2) {
        rec.outcome = "HIT_T2";
        rec.closePrice = inst.ltp;
        rec.closedAt = now;
        changed = true;
      }
    }

    activeSignals = remaining;
    if (changed) saveState();
  }

  function computeSignalAccuracy() {
    const recs = state.signalRecords;
    const t1 = recs.filter((r) => r.outcome === "HIT_T1").length;
    const t2 = recs.filter((r) => r.outcome === "HIT_T2").length;
    const sl = recs.filter((r) => r.outcome === "HIT_SL").length;
    const expired = recs.filter((r) => r.outcome === "EXPIRED").length;
    const decided = t1 + t2 + sl;
    const accuracy = decided > 0 ? ((t1 + t2) / decided) * 100 : 0;
    return { total: recs.length, t1, t2, sl, expired, accuracy };
  }

  // =========================================================================
  // 8. EXECUTION ENGINE: ORDERS, MODIFY PENDING, AVERAGE POSITION, CAPITAL
  // =========================================================================
  function getUsedMargin() {
    return state.positions.reduce((sum, p) => {
      const inst = market.get(p.symbol);
      return sum + calculateMarginRequired(inst || { currency: "₹", type: "EQUITY" }, p.qty, p.avgEntry, p.product);
    }, 0);
  }

  function getTotalUnrealisedPnl() {
    return state.positions.reduce((sum, p) => sum + getPositionPnl(p), 0);
  }

  function getPositionPnl(pos) {
    const inst = market.get(pos.symbol);
    if (!inst) return 0;
    const diff = pos.side === "BUY" ? (inst.ltp - pos.avgEntry) : (pos.avgEntry - inst.ltp);
    return diff * pos.qty * getInrMultiplier(inst);
  }

  function placeOrder({ symbol, side, product, orderType, lots, limitPrice, triggerPrice, stopLoss, target }) {
    const inst = market.get(symbol);
    if (!inst) return { ok: false, error: "Instrument not found" };
    const cleanLots = Math.max(1, Math.floor(Number(lots) || 1));
    const qty = cleanLots * inst.lotSize;
    const refPrice = orderType === "MARKET" ? inst.ltp : (Number(limitPrice) || Number(triggerPrice) || inst.ltp);

    // Only the exposure this order ADDS needs margin. Quantity that offsets an existing
    // opposite position releases margin instead of consuming it, so a pure exit (or a
    // reversal) must never be rejected for want of margin.
    const offsetPos = state.positions.find(
      (p) => p.symbol === symbol && p.product === product && p.side !== side
    );
    const offsetQty = offsetPos ? Math.min(offsetPos.qty, qty) : 0;
    const newExposureQty = qty - offsetQty;
    const neededMargin = newExposureQty > 0
      ? calculateMarginRequired(inst, newExposureQty, refPrice, product)
      : 0;
    const releasedMargin = offsetQty > 0
      ? calculateMarginRequired(inst, offsetQty, offsetPos.avgEntry, product)
      : 0;
    const availMargin = state.capital + getTotalUnrealisedPnl() - getUsedMargin() + releasedMargin;
    if (neededMargin > availMargin) {
      return { ok: false, error: `Insufficient margin. Need ${fmtInr(neededMargin)}, available ${fmtInr(availMargin)}.` };
    }

    const order = {
      id: genId("ord"),
      symbol,
      side,
      product,
      orderType,
      lots: cleanLots,
      lotSize: inst.lotSize,
      qty,
      limitPrice: orderType === "LIMIT" || orderType === "SL_LIMIT" ? Number(limitPrice) || inst.ltp : null,
      triggerPrice: orderType === "SL_LIMIT" || orderType === "SL_MARKET" ? Number(triggerPrice) || inst.ltp : null,
      stopLoss: Number(stopLoss) > 0 ? Number(stopLoss) : null,
      target: Number(target) > 0 ? Number(target) : null,
      status: "PENDING",
      fillPrice: null,
      charges: null,
      createdAt: Date.now(),
    };

    state.orders.unshift(order);
    if (orderType === "MARKET") {
      executeOrder(order, inst.ltp);
    } else {
      saveState();
      showToast(`Pending ${side} ${orderType} placed for ${symbol} (${fmtQtyLots(qty, inst.lotSize)})`, "info");
      sendBrowserNotification(`Order Placed: ${symbol}`, `${side} ${orderType} ${fmtQtyLots(qty, inst.lotSize)}`);
    }
    renderAllViews();
    return { ok: true };
  }

  function executeOrder(order, fillPrice) {
    const inst = market.get(order.symbol);
    if (!inst) return;
    const price = roundTick(fillPrice, inst.tickSize);
    const charges = calculateOrderCharges(inst, order.side, order.qty, price, order.product);

    order.status = "FILLED";
    order.fillPrice = price;
    order.filledAt = Date.now();
    order.charges = charges;

    // Check if an existing position exists for same symbol & product
    const existingIdx = state.positions.findIndex((p) => p.symbol === order.symbol && p.product === order.product);
    if (existingIdx >= 0) {
      const pos = state.positions[existingIdx];
      if (pos.side === order.side) {
        // Scale-in / Average automatically
        state.capital -= charges.total;
        const totalQty = pos.qty + order.qty;
        pos.avgEntry = roundTick(((pos.avgEntry * pos.qty) + (price * order.qty)) / totalQty, inst.tickSize);
        pos.qty = totalQty;
        pos.lots = Math.round(totalQty / pos.lotSize);
        pos.entryCharges = sumCharges(pos.entryCharges, charges);
        if (order.stopLoss) pos.stopLoss = order.stopLoss;
        if (order.target) pos.target = order.target;
      } else {
        // Opposite side: close (or reduce) the position, and if the order is LARGER than
        // the position, flip into a new position with the surplus. Previously the surplus
        // was silently discarded - the order reported FILLED for the full quantity and was
        // charged for it, but the trader was left flat instead of reversed.
        const closeQty = Math.min(pos.qty, order.qty);
        const surplusQty = order.qty - closeQty;
        // closePositionInternal books the exit leg against capital, so these charges must
        // NOT be deducted here too.
        const closeCharges = surplusQty > 0 ? scaleCharges(charges, closeQty / order.qty) : charges;
        closePositionInternal(
          pos,
          closeQty,
          price,
          surplusQty > 0 ? "Order Fill (Reversal)" : "Order Fill",
          closeCharges
        );
        if (surplusQty > 0) {
          const openCharges = scaleCharges(charges, surplusQty / order.qty);
          state.capital -= openCharges.total;
          state.positions.unshift({
            id: genId("pos"),
            symbol: order.symbol,
            side: order.side,
            product: order.product,
            qty: surplusQty,
            lotSize: inst.lotSize,
            lots: Math.max(1, Math.round(surplusQty / inst.lotSize)),
            avgEntry: price,
            stopLoss: order.stopLoss,
            target: order.target,
            entryCharges: openCharges,
            openedAt: Date.now(),
          });
        }
      }
    } else {
      state.capital -= charges.total;
      state.positions.unshift({
        id: genId("pos"),
        symbol: order.symbol,
        side: order.side,
        product: order.product,
        qty: order.qty,
        lotSize: inst.lotSize,
        lots: order.lots,
        avgEntry: price,
        stopLoss: order.stopLoss,
        target: order.target,
        entryCharges: charges,
        openedAt: Date.now(),
      });
    }

    saveState();
    const msg = `${order.side} ${order.symbol} filled @ ${fmtPrice(price, inst.currency)} • Qty ${fmtQtyLots(order.qty, inst.lotSize)} • Charges ${fmtInr(charges.total)}`;
    showToast(msg, "success");
    sendBrowserNotification(`Trade Executed: ${order.symbol}`, msg);
  }

  // Feature 2: Modify Pending Order
  function modifyPendingOrder(orderId, { lots, limitPrice, triggerPrice, stopLoss, target }) {
    const order = state.orders.find((o) => o.id === orderId && o.status === "PENDING");
    if (!order) return { ok: false, error: "Pending order not found." };
    const inst = market.get(order.symbol);
    if (!inst) return { ok: false, error: "Instrument not found." };

    const cleanLots = Math.max(1, Math.floor(Number(lots) || 1));
    order.lots = cleanLots;
    order.qty = cleanLots * inst.lotSize;
    if (order.orderType === "LIMIT" || order.orderType === "SL_LIMIT") {
      order.limitPrice = roundTick(Number(limitPrice) || order.limitPrice || inst.ltp, inst.tickSize);
    }
    if (order.orderType === "SL_LIMIT" || order.orderType === "SL_MARKET") {
      order.triggerPrice = roundTick(Number(triggerPrice) || order.triggerPrice || inst.ltp, inst.tickSize);
    }
    order.stopLoss = Number(stopLoss) > 0 ? roundTick(Number(stopLoss), inst.tickSize) : null;
    order.target = Number(target) > 0 ? roundTick(Number(target), inst.tickSize) : null;

    saveState();
    const msg = `Modified pending ${order.symbol}: ${fmtQtyLots(order.qty, inst.lotSize)}`;
    showToast(msg, "success");
    sendBrowserNotification(`Order Modified: ${order.symbol}`, msg);
    renderAllViews();
    return { ok: true };
  }

  // Feature 3: Average Running Trade (Scale-in extra lots)
  function averageRunningPosition(posId, addLots, execPrice) {
    const pos = state.positions.find((p) => p.id === posId);
    if (!pos) return { ok: false, error: "Position not found." };
    const inst = market.get(pos.symbol);
    if (!inst) return { ok: false, error: "Instrument not found." };

    const extraLots = Math.max(1, Math.floor(Number(addLots) || 1));
    const extraQty = extraLots * pos.lotSize;
    const price = roundTick(Number(execPrice) || inst.ltp, inst.tickSize);

    const extraMargin = calculateMarginRequired(inst, extraQty, price, pos.product);
    const availMargin = state.capital + getTotalUnrealisedPnl() - getUsedMargin();
    if (extraMargin > availMargin) {
      return { ok: false, error: `Insufficient margin to average. Need ${fmtInr(extraMargin)}, available ${fmtInr(availMargin)}.` };
    }

    const charges = calculateOrderCharges(inst, pos.side, extraQty, price, pos.product);
    const oldQty = pos.qty;
    const newQty = oldQty + extraQty;
    const newAvg = roundTick(((pos.avgEntry * oldQty) + (price * extraQty)) / newQty, inst.tickSize);

    pos.qty = newQty;
    pos.lots = Math.round(newQty / pos.lotSize);
    pos.avgEntry = newAvg;
    pos.entryCharges = sumCharges(pos.entryCharges, charges);
    state.capital -= charges.total;

    // Log averaging execution in Orders ledger
    state.orders.unshift({
      id: genId("avg"),
      symbol: pos.symbol,
      side: pos.side,
      product: pos.product,
      orderType: "AVERAGE",
      lots: extraLots,
      lotSize: pos.lotSize,
      qty: extraQty,
      limitPrice: null,
      triggerPrice: null,
      stopLoss: pos.stopLoss,
      target: pos.target,
      status: "FILLED",
      fillPrice: price,
      charges,
      createdAt: Date.now(),
      filledAt: Date.now(),
    });

    // Sync any pending opposite SL/Target orders for this symbol to new total quantity
    state.orders.forEach((o) => {
      if (o.status === "PENDING" && o.symbol === pos.symbol && o.side !== pos.side && o.product === pos.product) {
        o.qty = newQty;
        o.lots = pos.lots;
      }
    });

    saveState();
    const msg = `Averaged ${pos.symbol}: +${extraLots} lot(s) @ ${fmtPrice(price, inst.currency)} → New Avg ${fmtPrice(newAvg, inst.currency)} (${fmtQtyLots(newQty, pos.lotSize)})`;
    showToast(msg, "success");
    sendBrowserNotification(`Position Averaged: ${pos.symbol}`, msg);
    renderAllViews();
    return { ok: true };
  }

  function closePositionInternal(pos, closeQty, exitPrice, reason = "Market Exit", precomputedExitCharges = null) {
    const inst = market.get(pos.symbol);
    if (!inst) return;
    const exitSide = pos.side === "BUY" ? "SELL" : "BUY";
    const exitCharges = precomputedExitCharges || calculateOrderCharges(inst, exitSide, closeQty, exitPrice, pos.product);
    const ratio = closeQty / pos.qty;
    const entryChargesShare = {
      brokerage: (pos.entryCharges?.brokerage || 0) * ratio,
      stt: (pos.entryCharges?.stt || 0) * ratio,
      exchangeTxn: (pos.entryCharges?.exchangeTxn || 0) * ratio,
      sebi: (pos.entryCharges?.sebi || 0) * ratio,
      stampDuty: (pos.entryCharges?.stampDuty || 0) * ratio,
      gst: (pos.entryCharges?.gst || 0) * ratio,
      total: (pos.entryCharges?.total || 0) * ratio,
    };
    const totalCharges = sumCharges(entryChargesShare, exitCharges);

    const rawDiff = pos.side === "BUY" ? (exitPrice - pos.avgEntry) : (pos.avgEntry - exitPrice);
    const grossPnl = rawDiff * closeQty * getInrMultiplier(inst);
    const netPnl = grossPnl - totalCharges.total;

    // Entry charges were deducted on open; now add grossPnl and deduct exitCharges
    state.capital += grossPnl - exitCharges.total;
    state.realisedPnl += netPnl;

    state.journal.unshift({
      id: genId("jrn"),
      symbol: pos.symbol,
      side: pos.side,
      product: pos.product,
      qty: closeQty,
      lotSize: pos.lotSize,
      lots: Math.max(1, Math.round(closeQty / pos.lotSize)),
      entryPrice: pos.avgEntry,
      exitPrice,
      grossPnl,
      charges: totalCharges,
      netPnl,
      reason,
      note: "",
      closedAt: Date.now(),
    });

    if (!precomputedExitCharges) {
      state.orders.unshift({
        id: genId("exit"),
        symbol: pos.symbol,
        side: exitSide,
        product: pos.product,
        orderType: "MARKET",
        lots: Math.max(1, Math.round(closeQty / pos.lotSize)),
        lotSize: pos.lotSize,
        qty: closeQty,
        status: "FILLED",
        fillPrice: exitPrice,
        charges: exitCharges,
        createdAt: Date.now(),
        filledAt: Date.now(),
      });
    }

    if (closeQty >= pos.qty) {
      state.positions = state.positions.filter((p) => p.id !== pos.id);
    } else {
      pos.qty -= closeQty;
      pos.lots = Math.max(1, Math.round(pos.qty / pos.lotSize));
      // The closed slice's share of the entry charges has just been booked into the
      // journal. Leave only the remainder on the position, otherwise the next exit
      // books the original entry charges a second time.
      pos.entryCharges = scaleCharges(pos.entryCharges, 1 - ratio);
    }

    saveState();
    const msg = `Closed ${pos.symbol} (${reason}): Net ${fmtInr(netPnl, true)} (Charges ${fmtInr(totalCharges.total)})`;
    showToast(msg, netPnl >= 0 ? "success" : "warn");
    sendBrowserNotification(`Position Closed: ${pos.symbol}`, msg);
  }

  function evaluatePendingOrdersAndRisk() {
    let changed = false;

    // 1. Trigger pending Limit / SL orders
    for (const order of state.orders) {
      if (order.status !== "PENDING") continue;
      const inst = market.get(order.symbol);
      if (!inst) continue;
      const ltp = inst.ltp;

      if (order.orderType === "LIMIT" && order.limitPrice != null) {
        const hit = order.side === "BUY" ? ltp <= order.limitPrice : ltp >= order.limitPrice;
        if (hit) {
          executeOrder(order, order.limitPrice);
          changed = true;
        }
      } else if ((order.orderType === "SL_LIMIT" || order.orderType === "SL_MARKET") && order.triggerPrice != null) {
        const triggered = order.side === "BUY" ? ltp >= order.triggerPrice : ltp <= order.triggerPrice;
        if (triggered) {
          const fill = order.orderType === "SL_LIMIT" && order.limitPrice != null ? order.limitPrice : ltp;
          executeOrder(order, fill);
          changed = true;
        }
      }
    }

    // 2. Check Position SL, Target, and 15:15 / 15:40 India Intraday Auto Square-Off
    const snapshot = [...state.positions];
    for (const pos of snapshot) {
      const inst = market.get(pos.symbol);
      if (!inst) continue;
      const ltp = inst.ltp;

      if (pos.stopLoss != null) {
        const slHit = pos.side === "BUY" ? ltp <= pos.stopLoss : ltp >= pos.stopLoss;
        if (slHit) {
          closePositionInternal(pos, pos.qty, ltp, "Stop Loss Hit");
          changed = true;
          continue;
        }
      }

      if (pos.target != null) {
        const tgtHit = pos.side === "BUY" ? ltp >= pos.target : ltp <= pos.target;
        if (tgtHit) {
          closePositionInternal(pos, pos.qty, ltp, "Target Hit");
          changed = true;
          continue;
        }
      }

      if (pos.product === "INTRADAY" && isIntradaySquareOffDue(inst)) {
        const info = getIntradaySquareOffInfo(inst);
        closePositionInternal(pos, pos.qty, ltp, `Auto Square-Off (${info.label})`);
        changed = true;
      }
    }

    if (changed) renderAllViews();
  }

  // Feature 11: Capital Management (Add / Reduce / Reset + Persistent Ledger)
  function applyCapitalAction(mode, amount, note) {
    const amt = Number(amount);
    if (!Number.isFinite(amt) || amt <= 0) {
      return { ok: false, error: "Enter a valid positive amount." };
    }
    const cleanNote = (note || "").trim();

    if (mode === "ADD") {
      state.capital += amt;
      state.capitalLedger.unshift({
        id: genId("cap"),
        type: "ADD",
        amount: amt,
        balanceAfter: state.capital,
        note: cleanNote || "Added Paper Capital",
        time: Date.now(),
      });
      showToast(`Added ${fmtInr(amt)} to paper capital`, "success");
    } else if (mode === "REDUCE") {
      const avail = Math.max(0, state.capital - getUsedMargin());
      if (amt > avail) {
        return { ok: false, error: `Cannot reduce more than free margin (${fmtInr(avail)}).` };
      }
      state.capital -= amt;
      state.capitalLedger.unshift({
        id: genId("cap"),
        type: "REDUCE",
        amount: amt,
        balanceAfter: state.capital,
        note: cleanNote || "Reduced Paper Capital",
        time: Date.now(),
      });
      showToast(`Reduced ${fmtInr(amt)} from paper capital`, "warn");
    } else if (mode === "RESET") {
      state.capital = amt;
      state.realisedPnl = 0;
      state.positions = [];
      state.orders = [];
      state.capitalLedger.unshift({
        id: genId("cap"),
        type: "RESET",
        amount: amt,
        balanceAfter: state.capital,
        note: cleanNote || "Account Reset",
        time: Date.now(),
      });
      showToast(`Paper account reset to ${fmtInr(amt)}`, "info");
    }

    saveState();
    renderAllViews();
    return { ok: true };
  }

  // =========================================================================
  // 9. TRADINGVIEW-STYLE INTERACTIVE CANVAS CHART
  // =========================================================================
  // ---------------------------------------------------------------------------------------------
  // Chart library. The built-in canvas below stays the default; every other library is drawn by
  // the shared chart page (shared/chart.html, the same page the Android app runs) in an iframe,
  // driven through its window.PaperPulse API. The page reports back through
  // window.PaperPulseWebBridges[<iframe name>].
  // ---------------------------------------------------------------------------------------------
  const CHART_LIBRARIES = [
    { id: "native", label: "Built-in canvas", summary: "The web app's own chart, with Range measure, the zoom buttons and click-to-trade.", license: "PaperPulse" },
    { id: "lightweight", label: "TradingView Lightweight Charts", summary: "Fast TradingView chart with built-in Candlekit drawing tools (trendlines, rays, Fibonacci, channels, rectangles, plus Shift-drag ruler), tap-to-trade, and labelled position lines. Saved per symbol.", license: "Apache-2.0 · TradingView + MIT · Candlekit 0.2.1" },
    { id: "klinecharts", label: "KLineCharts (Advanced)", summary: "Closest to TradingView Advanced Charts: on-chart indicator picker (Volume Profile with POC/HVNs, EMA, BOLL, RSI, MACD, KDJ & more in separate sub-panes), draggable drawing tools with live thickness/color/opacity popup, and OHLC + indicator legend.", license: "Apache-2.0 · KLineCharts 10.1.1" },
    { id: "openalgo", label: "OpenAlgo Charts", summary: "Its own canvas engine with a volume pane. Zone boxes are not drawn.", license: "Apache-2.0 · openalgo-charts 2.7.5" },
    { id: "echarts", label: "Apache ECharts", summary: "General-purpose charting with a volume grid and labelled levels.", license: "Apache-2.0 · ECharts 6.1.0" },
    { id: "uplot", label: "uPlot", summary: "The smallest and fastest. Drag to zoom, double-click to reset.", license: "MIT · uPlot 1.6.32" }
  ];
  const CHART_FRAME_NAME = "pp_web_chart";
  let chartEngineFailed = null; // a library that failed to start this session; the canvas covers for it
  let chartEngineSignature = "";

  function activeChartLibrary() {
    const raw = state.chartLibrary || "native";
    const id = raw === "lightweight-candlekit" ? "lightweight" : raw;
    if (id === "native" || id === chartEngineFailed) return "native";
    return CHART_LIBRARIES.some((l) => l.id === id) ? id : "native";
  }

  const webChartBridge = {
    onChartReady() {
      chartEngineSignature = "";
      if (currentTab === "chart") drawChart();
    },
    onChartFailed(reason) {
      chartEngineFailed = state.chartLibrary;
      showToast(`Chart library unavailable (${reason}). Using the built-in canvas.`, "warn");
      renderSettings();
      if (currentTab === "chart") drawChart();
    },
    onCrosshairMove(time, open, high, low, close, volume, hovering) {
      const legend = document.getElementById("chartLegend");
      if (!legend || !Number.isFinite(close)) return;
      const when = hovering ? `${fmtIstDateTime(time * 1000)} IST` : `${currentChartSymbol} (${currentTf})`;
      legend.textContent = `${when}  |  O ${open.toFixed(2)}  H ${high.toFixed(2)}  L ${low.toFixed(2)}  C ${close.toFixed(2)}` +
        (chartClickTradeMode ? "  |  Click a price level to place an order" : "");
    },
    onChartClick(x, y, price) {
      if (!chartClickTradeMode || chartMeasureMode || !Number.isFinite(price) || price <= 0) return;
      openClickOrderOverlay(price, x, y);
    }
  };
  window.PaperPulseWebBridges = window.PaperPulseWebBridges || {};
  window.PaperPulseWebBridges[CHART_FRAME_NAME] = webChartBridge;

  /** Draws the chart with a library through the shared page; returns once data has been sent. */
  let sdZoneMemo = { key: "", zones: [] };

  /**
   * Demand/supply zones to draw when the D/S Zones toggle is on: the nearest three fresh or
   * once-tested zones on each side of price. Only on real exchange history, never on the
   * simulator's seeded candles, where a "zone" would be noise dressed up as structure.
   */
  function sdZonesForChart(symbol, tf, candles) {
    if (!Zones || !document.getElementById("toggleZones")?.checked) return [];
    if (!liveHistoryFetched.has(`${symbol}_${tf}`) || candles.length < 10) return [];
    const last = candles[candles.length - 1];
    const key = `${symbol}|${tf}|${candles.length}|${last.time}|${last.high}|${last.low}|${last.close}`;
    if (sdZoneMemo.key === key) return sdZoneMemo.zones;
    const zones = Zones.detectZones(candles, { maxTests: 1 });
    const price = last.close;
    const picked = Zones.nearestZones(zones, price, "demand").slice(0, 3)
      .concat(Zones.nearestZones(zones, price, "supply").slice(0, 3));
    sdZoneMemo = { key, zones: picked };
    return picked;
  }

  function renderChartWithEngine(engineId) {
    const canvas = document.getElementById("candleCanvas");
    const container = document.getElementById("chartCanvasContainer");
    if (!canvas || !container) return;
    let frame = document.getElementById("chartEngineFrame");
    if (frame && frame.dataset.engine !== engineId) {
      frame.remove();
      frame = null;
    }
    if (!frame) {
      frame = document.createElement("iframe");
      frame.id = "chartEngineFrame";
      // The name must be set before the page loads: it is how the page finds its bridge.
      frame.name = CHART_FRAME_NAME;
      frame.dataset.engine = engineId;
      frame.title = "Price chart";
      frame.className = "chart-engine-frame";
      frame.src = "./shared/chart.html?engine=" + encodeURIComponent(engineId);
      chartEngineSignature = "";
      container.insertBefore(frame, canvas);
    }
    canvas.style.display = "none";
    frame.style.display = "block";

    const P = frame.contentWindow && frame.contentWindow.PaperPulse;
    if (!P) return; // still loading; onChartReady redraws
    const inst = market.get(currentChartSymbol);
    const all = getCandles(currentChartSymbol, currentTf);
    if (!inst || all.length === 0) return;
    renderChartHeader(inst, all);

    const last = all[all.length - 1];
    const isLight = document.documentElement.getAttribute("data-theme") === "light";
    const showEma = document.getElementById("toggleEma")?.checked;
    const showVwap = document.getElementById("toggleVwap")?.checked;
    const positions = state.positions.filter((p) => p.symbol === currentChartSymbol);
    const pending = state.orders.filter((o) => o.symbol === currentChartSymbol && o.status === "PENDING");

    // Only send when something drawn has changed: drawChart runs on every tick.
    const head = [engineId, currentChartSymbol, currentTf].join("|");
    const signature = [
      head, all.length, last.time, last.open, last.high, last.low, last.close, isLight, showEma, showVwap,
      Boolean(document.getElementById("toggleZones")?.checked),
      JSON.stringify(positions.map((p) => [p.side, p.qty, p.avgEntry, p.stopLoss, p.target])),
      JSON.stringify(pending.map((o) => [o.side, o.qty, o.orderType, o.limitPrice, o.triggerPrice])),
      clickOrderDraft && clickOrderDraft.symbol === currentChartSymbol ? clickOrderDraft.price : ""
    ].join("|");
    if (signature === chartEngineSignature) return;
    const newView = !chartEngineSignature.startsWith(head + "|");
    chartEngineSignature = signature;

    const sec = (c) => Math.floor(c.time / 1000);
    P.setSymbol(currentChartSymbol);
    P.setTheme(isLight ? "light" : "dark");
    P.setTimeZone("Asia/Kolkata");
    P.setWatermark(`${currentChartSymbol} · ${currentTf}`);
    P.setCandles(JSON.stringify(all.map((c) => ({
      time: sec(c), open: c.open, high: c.high, low: c.low, close: c.close, volume: c.volume || 0
    }))));
    P.setVolume(JSON.stringify(all.map((c) => ({
      time: sec(c), value: c.volume || 0, color: c.close >= c.open ? "rgba(38,166,154,0.45)" : "rgba(239,83,80,0.45)"
    }))));
    P.setSeriesVisibility(JSON.stringify({ sma20: false, volume: true, renko: false }));

    const lines = [];
    const addSeries = (id, values, color, width) => lines.push({
      id, color, width, style: 0,
      points: all.map((c, i) => ({ time: sec(c), value: Number.isFinite(values[i]) ? values[i] : null }))
    });
    if (showEma) {
      addSeries("ema9", calcEmaSeries(all, 9), "#38bdf8", 1);
      addSeries("ema21", calcEmaSeries(all, 21), "#f59e0b", 1);
      addSeries("ema50", calcEmaSeries(all, 50), "#a855f7", 1);
    }
    if (showVwap) addSeries("vwap", calcVwapSeries(all), "#ec4899", 2);
    P.setLineOverlays(JSON.stringify(lines));

    // The same levels the canvas draws: open positions with their stop and target, pending orders,
    // and the draft level while the click-to-trade popover is open.
    P.clearOverlays();
    positions.forEach((pos, i) => {
      const pnl = getPositionPnl(pos);
      P.addPriceLine(`pos_${i}`, pos.avgEntry, pos.side === "BUY" ? "#16a34a" : "#dc2626",
        `POS ${pos.side} ${pos.qty} • ${pnl >= 0 ? "+" : ""}${fmtInr(pnl)}`, 0, 2);
      if (Number.isFinite(pos.stopLoss) && pos.stopLoss > 0) P.addPriceLine(`pos_sl_${i}`, pos.stopLoss, "#ef4444", "POS SL", 2, 1);
      if (Number.isFinite(pos.target) && pos.target > 0) P.addPriceLine(`pos_tgt_${i}`, pos.target, "#10b981", "POS TGT", 2, 1);
    });
    pending.forEach((ord, i) => {
      const price = Number(ord.limitPrice) || Number(ord.triggerPrice);
      if (!Number.isFinite(price) || price <= 0) return;
      P.addPriceLine(`ord_${i}`, price, ord.side === "BUY" ? "#0284c7" : "#d97706",
        `PENDING ${ord.side} ${ord.orderType} ${ord.qty}`, 2, 2);
    });
    if (clickOrderDraft && clickOrderDraft.symbol === currentChartSymbol) {
      P.addPriceLine("draft", clickOrderDraft.price, "#38bdf8", "ORDER LEVEL", 2, 2);
    }
    sdZonesForChart(currentChartSymbol, currentTf, all).forEach((z) => {
      const start = all[z.baseStart];
      if (!start) return;
      P.addZoneBox(`sd_${z.id}`, Math.max(z.proximal, z.distal), Math.min(z.proximal, z.distal), sec(start), 0,
        z.kind === "demand" ? "#16a34a" : "#dc2626", Zones.zoneLabel(z));
    });
    P.setMarkers("[]");
    if (newView) P.fitContent();

    renderChartActiveLinesBar(positions, pending, inst);
  }

  function renderSettings() {
    const host = document.getElementById("chartLibraryOptions");
    if (!host) return;
    const selected = state.chartLibrary || "native";
    host.innerHTML = CHART_LIBRARIES.map((lib) => `
      <label class="chart-library-option">
        <input type="radio" name="chartLibrary" value="${esc(lib.id)}" ${lib.id === selected ? "checked" : ""} />
        <span>
          <div class="cl-label">${esc(lib.label)}</div>
          <div class="cl-summary">${esc(lib.summary)}</div>
          <div class="cl-license">${esc(lib.license)}</div>
          ${lib.id === chartEngineFailed ? `<div class="cl-failed">Couldn't start this session — the built-in canvas is standing in.</div>` : ""}
        </span>
      </label>
    `).join("");
  }

  function syncSoundAlertControls() {
    const cfg = state.soundAlerts || DEFAULT_SOUND_ALERTS;
    const btn = document.getElementById("toggleSoundAlertsBtn");
    if (btn) {
      btn.textContent = cfg.enabled ? "🔊 Sound" : "🔇 Sound";
      btn.classList.toggle("active-tool", Boolean(cfg.enabled));
    }
    const master = document.getElementById("soundAlertsMaster");
    if (master) master.checked = Boolean(cfg.enabled);
    const highEl = document.getElementById("soundHighBreakout");
    if (highEl) highEl.checked = Boolean(cfg.highBreakout);
    const lowEl = document.getElementById("soundLowBreakdown");
    if (lowEl) lowEl.checked = Boolean(cfg.lowBreakdown);
    const volEl = document.getElementById("soundVolatilitySpike");
    if (volEl) volEl.checked = Boolean(cfg.volatilitySpike);
    const pctEl = document.getElementById("soundVolatilityPct");
    if (pctEl) pctEl.value = String(cfg.volatilityThresholdPct ?? 0.75);
    const cdEl = document.getElementById("soundCooldownSec");
    if (cdEl) cdEl.value = String(cfg.cooldownSec ?? 45);
    const volSlider = document.getElementById("soundVolume");
    const volPct = Math.round((cfg.volume ?? 0.8) * 100);
    if (volSlider) volSlider.value = String(volPct);
    const volLbl = document.getElementById("soundVolumeLabel");
    if (volLbl) volLbl.textContent = `${volPct}%`;
    renderSoundAlertLog();
  }

  function bindSettings() {
    const host = document.getElementById("chartLibraryOptions");
    if (host) {
      host.addEventListener("change", (e) => {
        const input = e.target.closest("input[name=chartLibrary]");
        if (!input) return;
        state.chartLibrary = input.value;
        if (chartEngineFailed === input.value) chartEngineFailed = null; // a deliberate re-pick gets another try
        chartEngineSignature = "";
        saveState();
        renderSettings();
        const lib = CHART_LIBRARIES.find((l) => l.id === input.value);
        showToast(`Chart now drawn with ${lib ? lib.label : input.value}`, "info");
      });
      renderSettings();
    }

    const updateSoundCfg = (patch) => {
      state.soundAlerts = Object.assign({}, DEFAULT_SOUND_ALERTS, state.soundAlerts || {}, patch);
      saveState();
      syncSoundAlertControls();
    };
    const topSoundBtn = document.getElementById("toggleSoundAlertsBtn");
    if (topSoundBtn) {
      topSoundBtn.addEventListener("click", () => {
        const next = !(state.soundAlerts && state.soundAlerts.enabled);
        updateSoundCfg({ enabled: next });
        if (next) playWebAudioCue("HIGH_BREAKOUT", true);
        showToast(next ? "Breakout & volatility sound alerts enabled." : "Breakout & volatility sound alerts muted.", next ? "success" : "info");
      });
    }
    const master = document.getElementById("soundAlertsMaster");
    if (master) master.addEventListener("change", () => updateSoundCfg({ enabled: master.checked }));
    const highEl = document.getElementById("soundHighBreakout");
    if (highEl) highEl.addEventListener("change", () => updateSoundCfg({ highBreakout: highEl.checked }));
    const lowEl = document.getElementById("soundLowBreakdown");
    if (lowEl) lowEl.addEventListener("change", () => updateSoundCfg({ lowBreakdown: lowEl.checked }));
    const volEl = document.getElementById("soundVolatilitySpike");
    if (volEl) volEl.addEventListener("change", () => updateSoundCfg({ volatilitySpike: volEl.checked }));
    const pctEl = document.getElementById("soundVolatilityPct");
    if (pctEl) pctEl.addEventListener("change", () => updateSoundCfg({ volatilityThresholdPct: Math.max(0.1, Number(pctEl.value) || 0.75) }));
    const cdEl = document.getElementById("soundCooldownSec");
    if (cdEl) cdEl.addEventListener("change", () => updateSoundCfg({ cooldownSec: Math.max(5, Math.round(Number(cdEl.value) || 45)) }));
    const volSlider = document.getElementById("soundVolume");
    if (volSlider) volSlider.addEventListener("input", () => updateSoundCfg({ volume: Math.max(0, Math.min(1, Number(volSlider.value) / 100)) }));

    const testHigh = document.getElementById("testHighBreakoutSoundBtn");
    if (testHigh) testHigh.addEventListener("click", () => { playWebAudioCue("HIGH_BREAKOUT", true); showToast("Previewed Intraday High Breakout sound", "success"); });
    const testLow = document.getElementById("testLowBreakdownSoundBtn");
    if (testLow) testLow.addEventListener("click", () => { playWebAudioCue("LOW_BREAKDOWN", true); showToast("Previewed Intraday Low Breakdown sound", "warn"); });
    const testVol = document.getElementById("testVolatilitySoundBtn");
    if (testVol) testVol.addEventListener("click", () => { playWebAudioCue("VOLATILITY_SPIKE", true); showToast("Previewed Price Volatility Spike sound", "info"); });

    syncSoundAlertControls();
  }

  // ---------------------------------------------------------------------------------------------
  // Sorting and search for the Orders and Journal tables, on TanStack Table v9 (headless). It
  // owns the row model — which rows, in what order — while the existing row templates still
  // produce the markup, so every cell, badge and button renders exactly as before. If the bundle
  // failed to load, the tables simply render unsorted, as they always did.
  // ---------------------------------------------------------------------------------------------
  const tableViews = {
    orders: { sorting: [{ id: "createdAt", desc: true }], filter: "" },
    journal: { sorting: [{ id: "closedAt", desc: true }], filter: "" }
  };
  let tanstackFeatures = null;

  const TABLE_COLUMNS = {
    orders: [
      { id: "createdAt", accessorFn: (o) => Number(o.createdAt) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "symbol", accessorFn: (o) => o.symbol || "", sortingFn: "alphanumeric" },
      { id: "side", accessorFn: (o) => `${o.side || ""} ${o.orderType || ""}`, sortingFn: "alphanumeric" },
      { id: "qty", accessorFn: (o) => Number(o.qty) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "price", accessorFn: (o) => Number(o.fillPrice ?? o.limitPrice ?? o.triggerPrice) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "charges", accessorFn: (o) => (o.charges && Number(o.charges.total)) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "status", accessorFn: (o) => o.status || "", sortingFn: "alphanumeric" },
      { id: "product", accessorFn: (o) => (o.product === "INTRADAY" ? "MIS" : "NRML"), enableSorting: false }
    ],
    journal: [
      { id: "closedAt", accessorFn: (t) => Number(t.closedAt) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "symbol", accessorFn: (t) => t.symbol || "", sortingFn: "alphanumeric" },
      { id: "qty", accessorFn: (t) => Number(t.qty) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "side", accessorFn: (t) => t.side || "", enableSorting: false },
      { id: "grossPnl", accessorFn: (t) => Number(t.grossPnl) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "charges", accessorFn: (t) => (t.charges && Number(t.charges.total)) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "netPnl", accessorFn: (t) => Number(t.netPnl) || 0, sortingFn: "basic", enableGlobalFilter: false },
      { id: "reason", accessorFn: (t) => t.reason || "", enableSorting: false },
      { id: "note", accessorFn: (t) => t.note || "", enableSorting: false }
    ]
  };

  function tableRows(key, data) {
    const T = window.TanStackTable;
    if (!T || !Array.isArray(data)) return data;
    try {
      if (!tanstackFeatures) {
        tanstackFeatures = T.tableFeatures({
          coreReactivityFeature: T.storeReactivityBindings(),
          rowSortingFeature: T.rowSortingFeature,
          sortedRowModel: T.createSortedRowModel(),
          sortFns: { alphanumeric: T.sortFn_alphanumeric, basic: T.sortFn_basic },
          columnFilteringFeature: T.columnFilteringFeature,
          globalFilteringFeature: T.globalFilteringFeature,
          filteredRowModel: T.createFilteredRowModel(),
          filterFns: { includesString: T.filterFn_includesString }
        });
      }
      const view = tableViews[key];
      const table = T.constructTable({
        features: tanstackFeatures,
        columns: TABLE_COLUMNS[key],
        data,
        getRowId: (row, i) => String(row.id ?? i),
        globalFilterFn: "includesString"
      });
      table.setSorting(view.sorting);
      table.setGlobalFilter(view.filter);
      return table.getRowModel().rows.map((r) => r.original);
    } catch (e) {
      console.warn("Table sorting unavailable:", e && e.message ? e.message : e);
      return data;
    }
  }

  function syncSortHeaders(key) {
    const sort = tableViews[key].sorting[0];
    document.querySelectorAll(`th[data-sort-table="${key}"]`).forEach((th) => {
      const active = sort && sort.id === th.dataset.sortKey;
      th.classList.toggle("sort-asc", Boolean(active && !sort.desc));
      th.classList.toggle("sort-desc", Boolean(active && sort.desc));
      th.setAttribute("aria-sort", active ? (sort.desc ? "descending" : "ascending") : "none");
    });
  }

  function bindTableControls() {
    document.addEventListener("click", (e) => {
      const th = e.target.closest("th[data-sort-table]");
      if (!th) return;
      const key = th.dataset.sortTable;
      const id = th.dataset.sortKey;
      const current = tableViews[key].sorting[0];
      // Newest/largest first on a first click; then ascending; then back to the default order.
      if (!current || current.id !== id) tableViews[key].sorting = [{ id, desc: true }];
      else if (current.desc) tableViews[key].sorting = [{ id, desc: false }];
      else tableViews[key].sorting = key === "orders" ? [{ id: "createdAt", desc: true }] : [{ id: "closedAt", desc: true }];
      if (key === "orders") renderOrders(); else renderJournal();
    });
    [["ordersSearch", "orders"], ["journalSearch", "journal"]].forEach(([inputId, key]) => {
      const input = document.getElementById(inputId);
      if (!input) return;
      input.addEventListener("input", () => {
        tableViews[key].filter = input.value.trim();
        if (key === "orders") renderOrders(); else renderJournal();
      });
    });
  }

  function drawChart() {
    const canvas = document.getElementById("candleCanvas");
    if (!canvas) return;
    const chartLibrary = activeChartLibrary();
    // Candlekit and KLineCharts place their drawing toolbar down the left edge; shift the legend clear of it.
    const legend = document.getElementById("chartLegend");
    if (legend) legend.classList.toggle("beside-draw-toolbar", chartLibrary === "lightweight" || chartLibrary === "klinecharts");
    if (chartLibrary !== "native") {
      renderChartWithEngine(chartLibrary);
      return;
    }
    const engineFrame = document.getElementById("chartEngineFrame");
    if (engineFrame) engineFrame.style.display = "none";
    canvas.style.display = "";
    const container = canvas.parentElement;
    const dpr = window.devicePixelRatio || 1;
    const w = container.clientWidth;
    const h = container.clientHeight;
    if (w <= 0 || h <= 0) return;

    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(h * dpr);
    }

    const ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

    const inst = market.get(currentChartSymbol);
    if (!inst) return;
    const allCandles = getCandles(currentChartSymbol, currentTf);
    const total = allCandles.length;
    if (total === 0) return;

    const visibleCount = Math.max(15, Math.min(total, chartZoomCount));
    const maxOffset = Math.max(0, total - visibleCount);
    chartPanOffset = Math.max(0, Math.min(maxOffset, chartPanOffset));

    const endIdx = total - chartPanOffset;
    const startIdx = Math.max(0, endIdx - visibleCount);
    const slice = allCandles.slice(startIdx, endIdx);

    const ema9Full = calcEmaSeries(allCandles, 9);
    const ema21Full = calcEmaSeries(allCandles, 21);
    const ema50Full = calcEmaSeries(allCandles, 50);
    const vwapFull = calcVwapSeries(allCandles);

    const isLight = document.documentElement.getAttribute("data-theme") === "light";
    const bgCol = isLight ? "#ffffff" : "#0f172a";
    const gridCol = isLight ? "rgba(15,23,42,0.08)" : "rgba(148,163,184,0.12)";
    const textCol = isLight ? "#475569" : "#94a3b8";

    ctx.fillStyle = bgCol;
    ctx.fillRect(0, 0, w, h);

    const padLeft = 10;
    const padRight = 76;
    const padTop = 36;
    const padBottom = 30;
    const plotW = Math.max(10, w - padLeft - padRight);
    const plotH = Math.max(10, h - padTop - padBottom);

    let minP = Infinity;
    let maxP = -Infinity;
    slice.forEach((c) => {
      if (c.low < minP) minP = c.low;
      if (c.high > maxP) maxP = c.high;
    });
    const span = Math.max(inst.tickSize * 10, maxP - minP);
    minP -= span * 0.08;
    maxP += span * 0.08;

    const yFor = (p) => padTop + ((maxP - p) / (maxP - minP)) * plotH;
    const pFor = (y) => maxP - ((y - padTop) / plotH) * (maxP - minP);
    const stepX = plotW / slice.length;
    const xForLocal = (i) => padLeft + (i + 0.5) * stepX;

    lastChartGeom = { padLeft, padRight, padTop, padBottom, plotW, plotH, startIdx, endIdx, slice, stepX, minP, maxP, yFor, pFor };

    // Horizontal price grid + right price axis labels
    ctx.strokeStyle = gridCol;
    ctx.lineWidth = 1;
    ctx.font = "11px 'JetBrains Mono', monospace";
    ctx.fillStyle = textCol;
    ctx.textAlign = "left";

    const hLevels = 6;
    for (let i = 0; i <= hLevels; i++) {
      const y = padTop + (plotH * i) / hLevels;
      const p = pFor(y);
      ctx.beginPath();
      ctx.moveTo(padLeft, y);
      ctx.lineTo(padLeft + plotW, y);
      ctx.stroke();
      ctx.fillText(p.toFixed(p >= 1000 ? 1 : 2), padLeft + plotW + 6, y + 4);
    }

    // Vertical IST time grid + bottom IST time axis
    const timeStep = Math.max(1, Math.floor(slice.length / 7));
    ctx.textAlign = "center";
    for (let i = 0; i < slice.length; i += timeStep) {
      const x = xForLocal(i);
      ctx.beginPath();
      ctx.moveTo(x, padTop);
      ctx.lineTo(x, padTop + plotH);
      ctx.stroke();
      ctx.fillText(fmtIstShortAxis(slice[i].time, currentTf), x, h - 10);
    }

    // Bottom axis border
    ctx.strokeStyle = isLight ? "#cbd5e1" : "#334155";
    ctx.beginPath();
    ctx.moveTo(padLeft, padTop + plotH);
    ctx.lineTo(padLeft + plotW, padTop + plotH);
    ctx.stroke();

    // Demand/supply zones (D/S Zones toggle): from the base to the right edge, proximal line
    // solid, distal line dashed, label at the zone's left.
    const zoneLabels = [];
    ctx.save();
    ctx.beginPath();
    ctx.rect(padLeft, padTop, plotW, plotH);
    ctx.clip();
    sdZonesForChart(currentChartSymbol, currentTf, allCandles).forEach((z) => {
      if (z.baseStart >= endIdx) return;
      const x0 = xForLocal(Math.max(z.baseStart, startIdx) - startIdx) - stepX / 2;
      const x1 = padLeft + plotW;
      const yTop = yFor(Math.max(z.proximal, z.distal));
      const yBot = yFor(Math.min(z.proximal, z.distal));
      const rgb = z.kind === "demand" ? "34,197,94" : "239,68,68";
      ctx.fillStyle = `rgba(${rgb},${z.tests === 0 ? 0.16 : 0.09})`;
      ctx.fillRect(x0, yTop, x1 - x0, Math.max(1, yBot - yTop));
      ctx.strokeStyle = `rgba(${rgb},0.9)`;
      ctx.lineWidth = 1.6;
      ctx.setLineDash([]);
      ctx.beginPath();
      ctx.moveTo(x0, yFor(z.proximal));
      ctx.lineTo(x1, yFor(z.proximal));
      ctx.stroke();
      ctx.lineWidth = 1;
      ctx.setLineDash([4, 3]);
      ctx.beginPath();
      ctx.moveTo(x0, yFor(z.distal));
      ctx.lineTo(x1, yFor(z.distal));
      ctx.stroke();
      ctx.setLineDash([]);
      zoneLabels.push({ text: Zones.zoneLabel(z), x: x0 + 3, y: yTop, rgb });
    });
    ctx.restore();

    // Draw candles
    const bodyW = Math.max(2, Math.min(14, stepX * 0.68));
    slice.forEach((c, idx) => {
      const x = xForLocal(idx);
      const isUp = c.close >= c.open;
      const col = isUp ? "#22c55e" : "#ef4444";
      ctx.strokeStyle = col;
      ctx.fillStyle = col;

      // Wick
      ctx.lineWidth = 1.2;
      ctx.beginPath();
      ctx.moveTo(x, yFor(c.high));
      ctx.lineTo(x, yFor(c.low));
      ctx.stroke();

      // Body
      const topY = yFor(Math.max(c.open, c.close));
      const botY = yFor(Math.min(c.open, c.close));
      ctx.fillRect(x - bodyW / 2, topY, bodyW, Math.max(1.5, botY - topY));
    });

    // Zone labels go over the candles, on a backing so they stay readable.
    if (zoneLabels.length) {
      ctx.font = "600 10px 'JetBrains Mono', monospace";
      ctx.textAlign = "left";
      zoneLabels.forEach((l) => {
        const tw = ctx.measureText(l.text).width;
        const y = Math.min(Math.max(l.y, padTop), padTop + plotH - 14);
        const x = Math.min(l.x, padLeft + plotW - tw - 8);
        ctx.fillStyle = isLight ? "rgba(255,255,255,0.88)" : "rgba(15,23,42,0.85)";
        ctx.fillRect(x - 2, y + 1, tw + 6, 13);
        ctx.fillStyle = `rgba(${l.rgb},1)`;
        ctx.fillText(l.text, x + 1, y + 11);
      });
    }

    // Draw EMA & VWAP overlays
    const showEma = document.getElementById("toggleEma")?.checked;
    const showVwap = document.getElementById("toggleVwap")?.checked;

    const drawSeries = (fullArr, color, width = 1.5) => {
      ctx.strokeStyle = color;
      ctx.lineWidth = width;
      ctx.beginPath();
      let started = false;
      for (let i = 0; i < slice.length; i++) {
        const val = fullArr[startIdx + i];
        if (val == null) continue;
        const x = xForLocal(i);
        const y = yFor(val);
        if (!started) { ctx.moveTo(x, y); started = true; }
        else ctx.lineTo(x, y);
      }
      ctx.stroke();
    };

    if (showEma) {
      drawSeries(ema9Full, "#38bdf8", 1.4);
      drawSeries(ema21Full, "#f59e0b", 1.4);
      drawSeries(ema50Full, "#a855f7", 1.4);
    }
    if (showVwap) {
      drawSeries(vwapFull, "#ec4899", 1.5);
    }

    // Live LTP dashed horizontal line + right tag
    const ltpY = Math.max(padTop, Math.min(padTop + plotH, yFor(inst.ltp)));
    const isUpDay = inst.ltp >= inst.prevClose;
    const ltpCol = isUpDay ? "#16a34a" : "#dc2626";
    ctx.save();
    ctx.setLineDash([4, 4]);
    ctx.strokeStyle = ltpCol;
    ctx.lineWidth = 1.2;
    ctx.beginPath();
    ctx.moveTo(padLeft, ltpY);
    ctx.lineTo(padLeft + plotW, ltpY);
    ctx.stroke();
    ctx.restore();

    ctx.fillStyle = ltpCol;
    ctx.fillRect(padLeft + plotW + 2, ltpY - 10, padRight - 4, 20);
    ctx.fillStyle = "#ffffff";
    ctx.textAlign = "left";
    ctx.font = "bold 11px 'JetBrains Mono', monospace";
    ctx.fillText(inst.ltp.toFixed(inst.ltp >= 1000 ? 1 : 2), padLeft + plotW + 6, ltpY + 4);

    // Helper: draw persistent horizontal price indicator line + left badge + right axis tag
    const drawChartPriceLine = (price, label, color, dashed = false, lineWidth = 1.7) => {
      if (!Number.isFinite(price) || price <= 0) return;
      const ly = yFor(price);
      if (ly < padTop - 4 || ly > padTop + plotH + 4) return;
      const clampedY = Math.max(padTop + 2, Math.min(padTop + plotH - 2, ly));

      ctx.save();
      if (dashed) ctx.setLineDash([6, 4]);
      ctx.strokeStyle = color;
      ctx.lineWidth = lineWidth;
      ctx.beginPath();
      ctx.moveTo(padLeft, clampedY);
      ctx.lineTo(padLeft + plotW, clampedY);
      ctx.stroke();
      ctx.restore();

      // Left badge
      ctx.font = "bold 10.5px 'JetBrains Mono', monospace";
      const tw = ctx.measureText(label).width;
      const bw = Math.min(plotW * 0.65, tw + 14);
      const by = Math.max(padTop + 2, clampedY - 19);
      ctx.fillStyle = color;
      ctx.fillRect(padLeft + 4, by, bw, 17);
      ctx.fillStyle = "#ffffff";
      ctx.textAlign = "left";
      ctx.fillText(label, padLeft + 10, by + 12);

      // Right axis price pill
      ctx.fillStyle = color;
      ctx.fillRect(padLeft + plotW + 2, clampedY - 9, padRight - 4, 18);
      ctx.fillStyle = "#ffffff";
      ctx.textAlign = "left";
      ctx.font = "bold 10.5px 'JetBrains Mono', monospace";
      ctx.fillText(price.toFixed(price >= 1000 ? 1 : 2), padLeft + plotW + 6, clampedY + 3.5);
    };

    // Persistent horizontal line indicators: Open Positions (Entry + SL + Target)
    const symbolPositions = state.positions.filter((p) => p.symbol === currentChartSymbol);
    symbolPositions.forEach((pos) => {
      const pnl = getPositionPnl(pos);
      const pnlStr = `${pnl >= 0 ? "+" : ""}${fmtInr(pnl)}`;
      const posColor = pos.side === "BUY" ? "#16a34a" : "#dc2626";
      drawChartPriceLine(
        pos.avgEntry,
        `POS ${pos.side} ${pos.qty} • ${pnlStr}`,
        posColor,
        false,
        2.1
      );
      if (Number.isFinite(pos.stopLoss) && pos.stopLoss > 0) {
        drawChartPriceLine(pos.stopLoss, `POS SL`, "#ef4444", true, 1.5);
      }
      if (Number.isFinite(pos.target) && pos.target > 0) {
        drawChartPriceLine(pos.target, `POS TGT`, "#10b981", true, 1.5);
      }
    });

    // Persistent horizontal line indicators: Pending Orders (Limit / SL-M / SL-L)
    const symbolPendingOrders = state.orders.filter(
      (o) => o.symbol === currentChartSymbol && o.status === "PENDING"
    );
    symbolPendingOrders.forEach((ord) => {
      const ordPrice = Number(ord.limitPrice) || Number(ord.triggerPrice);
      if (!Number.isFinite(ordPrice) || ordPrice <= 0) return;
      const ordColor = ord.side === "BUY" ? "#0284c7" : "#d97706";
      drawChartPriceLine(
        ordPrice,
        `PENDING ${ord.side} ${ord.orderType} ${ord.qty}`,
        ordColor,
        true,
        1.7
      );
    });

    // Active draft click-order preview line while popover is open
    if (clickOrderDraft && clickOrderDraft.symbol === currentChartSymbol) {
      drawChartPriceLine(clickOrderDraft.price, `ORDER LEVEL`, "#38bdf8", true, 1.8);
    }

    // Sync interactive quick-action pills for active positions & pending orders on chart
    renderChartActiveLinesBar(symbolPositions, symbolPendingOrders, inst);

    // TradingView Time & Price Range Measure Overlay
    if (measurePointA && measurePointB) {
      const localA = measurePointA.barIdx - startIdx;
      const localB = measurePointB.barIdx - startIdx;
      const x1 = xForLocal(localA);
      const x2 = xForLocal(localB);
      const y1 = yFor(measurePointA.price);
      const y2 = yFor(measurePointB.price);

      const priceDelta = measurePointB.price - measurePointA.price;
      const pctDelta = measurePointA.price > 0 ? (priceDelta / measurePointA.price) * 100 : 0;
      const barDiff = Math.abs(measurePointB.barIdx - measurePointA.barIdx);
      const minsDiff = Math.round(Math.abs(measurePointB.time - measurePointA.time) / 60000);
      const durText = minsDiff >= 60 ? `${Math.floor(minsDiff / 60)}h ${minsDiff % 60}m` : `${minsDiff}m`;
      const isGain = priceDelta >= 0;

      ctx.fillStyle = isGain ? "rgba(34, 197, 94, 0.18)" : "rgba(239, 68, 68, 0.18)";
      ctx.strokeStyle = isGain ? "#22c55e" : "#ef4444";
      ctx.lineWidth = 1.5;
      const rx = Math.min(x1, x2);
      const ry = Math.min(y1, y2);
      const rw = Math.max(4, Math.abs(x2 - x1));
      const rh = Math.max(4, Math.abs(y2 - y1));
      ctx.fillRect(rx, ry, rw, rh);
      ctx.strokeRect(rx, ry, rw, rh);

      // Measurement callout box
      const label1 = `${priceDelta >= 0 ? "+" : ""}${priceDelta.toFixed(2)} (${pctDelta >= 0 ? "+" : ""}${pctDelta.toFixed(2)}%)`;
      const label2 = `${barDiff} bars • ${durText}`;
      const boxW = 178;
      const boxH = 40;
      const bx = Math.max(padLeft + 4, Math.min(padLeft + plotW - boxW - 4, (x1 + x2) / 2 - boxW / 2));
      const by = Math.max(padTop + 4, ry - boxH - 6);

      ctx.fillStyle = isGain ? "#15803d" : "#b91c1c";
      ctx.fillRect(bx, by, boxW, boxH);
      ctx.fillStyle = "#ffffff";
      ctx.textAlign = "center";
      ctx.font = "bold 11.5px 'JetBrains Mono', monospace";
      ctx.fillText(label1, bx + boxW / 2, by + 16);
      ctx.font = "10.5px 'JetBrains Mono', monospace";
      ctx.fillText(label2, bx + boxW / 2, by + 32);
    } else if (measurePointA && chartMeasureMode) {
      const localA = measurePointA.barIdx - startIdx;
      const x1 = xForLocal(localA);
      const y1 = yFor(measurePointA.price);
      ctx.fillStyle = "#3b82f6";
      ctx.beginPath();
      ctx.arc(x1, y1, 5, 0, Math.PI * 2);
      ctx.fill();
    }

    // Hover crosshair & dynamic OHLC legend
    if (hoverCrosshair && hoverCrosshair.x >= padLeft && hoverCrosshair.x <= padLeft + plotW && hoverCrosshair.y >= padTop && hoverCrosshair.y <= padTop + plotH) {
      ctx.save();
      ctx.setLineDash([3, 3]);
      ctx.strokeStyle = isLight ? "rgba(15,23,42,0.35)" : "rgba(226,232,240,0.35)";
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.moveTo(hoverCrosshair.x, padTop);
      ctx.lineTo(hoverCrosshair.x, padTop + plotH);
      ctx.moveTo(padLeft, hoverCrosshair.y);
      ctx.lineTo(padLeft + plotW, hoverCrosshair.y);
      ctx.stroke();
      ctx.restore();

      const hoverPrice = pFor(hoverCrosshair.y);
      ctx.fillStyle = chartClickTradeMode ? "#0284c7" : (isLight ? "#334155" : "#475569");
      ctx.fillRect(padLeft + plotW + 2, hoverCrosshair.y - 9, padRight - 4, 18);
      ctx.fillStyle = "#ffffff";
      ctx.textAlign = "left";
      ctx.font = "bold 10.5px 'JetBrains Mono', monospace";
      ctx.fillText(hoverPrice.toFixed(hoverPrice >= 1000 ? 1 : 2), padLeft + plotW + 6, hoverCrosshair.y + 3.5);

      const localBar = Math.max(0, Math.min(slice.length - 1, Math.floor((hoverCrosshair.x - padLeft) / stepX)));
      const hc = slice[localBar];
      if (hc) {
        document.getElementById("chartLegend").textContent =
          `${fmtIstDateTime(hc.time)} IST  |  O ${hc.open.toFixed(2)}  H ${hc.high.toFixed(2)}  L ${hc.low.toFixed(2)}  C ${hc.close.toFixed(2)}  |  Cursor ${hoverPrice.toFixed(2)}${chartClickTradeMode ? " (Click to Order)" : ""}`;
      }
    } else {
      const lastC = slice[slice.length - 1];
      if (lastC) {
        document.getElementById("chartLegend").textContent =
          `${currentChartSymbol} (${currentTf})  |  O ${lastC.open.toFixed(2)}  H ${lastC.high.toFixed(2)}  L ${lastC.low.toFixed(2)}  C ${lastC.close.toFixed(2)}  |  ${chartMeasureMode ? "Click 2 points to measure Range" : chartClickTradeMode ? "Click price level to place Buy/Sell order • Drag to pan" : "Scroll to zoom • Drag to pan"}`;
      }
    }

    renderChartHeader(inst, allCandles, ema9Full, ema21Full, vwapFull);
  }

  /**
   * The price header and indicator strip above the chart. Every chart library needs them, not just
   * the built-in canvas, so the series are computed here when the caller has none to hand over.
   */
  function renderChartHeader(inst, allCandles, ema9Full, ema21Full, vwapFull) {
    ema9Full = ema9Full || calcEmaSeries(allCandles, 9);
    ema21Full = ema21Full || calcEmaSeries(allCandles, 21);
    vwapFull = vwapFull || calcVwapSeries(allCandles);
    const chg = inst.ltp - inst.prevClose;
    const chgPct = inst.prevClose > 0 ? (chg / inst.prevClose) * 100 : 0;
    document.getElementById("chartLtp").textContent = fmtPrice(inst.ltp, inst.currency);
    const chgEl = document.getElementById("chartChange");
    chgEl.textContent = `${chg >= 0 ? "+" : ""}${chg.toFixed(2)} (${chgPct >= 0 ? "+" : ""}${chgPct.toFixed(2)}%)`;
    chgEl.className = `chart-change mono ${chg >= 0 ? "text-pos" : "text-neg"}`;

    const feedTag = document.getElementById("chartFeedTag");
    feedTag.textContent = inst.isLive ? "LIVE" : "SIM";
    feedTag.className = `feed-tag ${inst.isLive ? "live" : "sim"}`;
    document.getElementById("chartLotChip").textContent = `LOT ${inst.lotSize}`;
    document.getElementById("chartSessionHint").textContent = getIntradaySquareOffInfo(inst).window;

    const rsiVal = calcRsi(allCandles, 14);
    const atrVal = calcAtr(allCandles, 14);
    const e9Last = ema9Full[allCandles.length - 1];
    const e21Last = ema21Full[allCandles.length - 1];
    const vwLast = vwapFull[allCandles.length - 1];

    document.getElementById("chartIndicatorStrip").innerHTML = `
      <div class="ind-card"><div class="ind-card-label">RSI (14)</div><div class="ind-card-val mono ${rsiVal > 60 ? "text-pos" : rsiVal < 40 ? "text-neg" : ""}">${rsiVal.toFixed(1)}</div></div>
      <div class="ind-card"><div class="ind-card-label">ATR (14)</div><div class="ind-card-val mono">${atrVal.toFixed(2)}</div></div>
      <div class="ind-card"><div class="ind-card-label">EMA 9 / 21</div><div class="ind-card-val mono">${e9Last ? e9Last.toFixed(2) : "--"} / ${e21Last ? e21Last.toFixed(2) : "--"}</div></div>
      <div class="ind-card"><div class="ind-card-label">VWAP</div><div class="ind-card-val mono">${vwLast ? vwLast.toFixed(2) : "--"}</div></div>
      <div class="ind-card"><div class="ind-card-label">Data Source</div><div class="ind-card-val">${esc(inst.source)}</div></div>
    `;
  }

  function renderChartActiveLinesBar(positions, pendingOrders, inst) {
    const bar = document.getElementById("chartActiveLinesBar");
    if (!bar) return;
    if (positions.length === 0 && pendingOrders.length === 0) {
      bar.innerHTML = "";
      return;
    }
    const posHtml = positions.map((p) => {
      const pnl = getPositionPnl(p);
      const cls = p.side === "BUY" ? "pos-buy" : "pos-sell";
      return `<span class="cal-pill ${cls} mono">POS ${esc(p.side)} ${p.qty} @ ${p.avgEntry.toFixed(2)} (${pnl >= 0 ? "+" : ""}${fmtInr(pnl)}) <button type="button" class="cal-pill-act" data-action="exit-pos" data-pos-id="${esc(p.id)}">Exit</button></span>`;
    }).join("");

    const ordHtml = pendingOrders.map((o) => {
      const px = Number(o.limitPrice) || Number(o.triggerPrice) || inst.ltp;
      return `<span class="cal-pill ord-pending mono">PEND ${esc(o.side)} ${esc(o.orderType)} ${o.qty} @ ${px.toFixed(2)} <button type="button" class="cal-pill-act" data-action="cancel-order" data-order-id="${esc(o.id)}">Cancel</button></span>`;
    }).join("");

    bar.innerHTML = posHtml + ordHtml;
  }

  function closeClickOrderOverlay() {
    clickOrderDraft = null;
    const overlay = document.getElementById("chartClickOrderOverlay");
    if (overlay) overlay.hidden = true;
    if (currentTab === "chart") drawChart();
  }

  function refreshClickOrderOverlayLabels() {
    if (!clickOrderDraft) return;
    const inst = market.get(clickOrderDraft.symbol);
    if (!inst) return;
    const lotsEl = document.getElementById("ccoLotsInput");
    const lots = Math.max(1, Math.min(100, Math.floor(Number(lotsEl?.value) || 1)));
    if (lotsEl) lotsEl.value = String(lots);
    const qty = lots * inst.lotSize;
    const qtyHint = document.getElementById("ccoQtyHint");
    if (qtyHint) qtyHint.textContent = inst.lotSize > 1 ? `${qty} qty` : `${lots} qty`;

    const isBelowLtp = clickOrderDraft.price <= inst.ltp;
    const buyTypeLabel = isBelowLtp ? "Buy Limit" : "Buy SL-M";
    const sellTypeLabel = isBelowLtp ? "Sell SL-M" : "Sell Limit";
    const buyBtn = document.getElementById("ccoBuyBtn");
    const sellBtn = document.getElementById("ccoSellBtn");
    if (buyBtn) buyBtn.textContent = `${buyTypeLabel}`;
    if (sellBtn) sellBtn.textContent = `${sellTypeLabel}`;
    const hintEl = document.getElementById("ccoHint");
    if (hintEl) {
      hintEl.textContent = `${clickOrderDraft.symbol} LTP ${fmtPrice(inst.ltp, inst.currency)} • ${isBelowLtp ? "Below LTP" : "Above LTP"}`;
    }
  }

  function openClickOrderOverlay(price, clickX, clickY) {
    const inst = market.get(currentChartSymbol);
    const overlay = document.getElementById("chartClickOrderOverlay");
    const container = document.getElementById("chartCanvasContainer");
    if (!inst || !overlay || !container) return;

    const cleanPrice = roundTick(Math.max(inst.tickSize, price), inst.tickSize);
    clickOrderDraft = { symbol: currentChartSymbol, price: cleanPrice, x: clickX, y: clickY };

    const priceLabel = document.getElementById("ccoPriceLabel");
    if (priceLabel) priceLabel.textContent = fmtPrice(cleanPrice, inst.currency);

    overlay.hidden = false;
    const cw = container.clientWidth;
    const ch = container.clientHeight;
    const ow = overlay.offsetWidth || 248;
    const oh = overlay.offsetHeight || 152;
    const left = Math.max(10, Math.min(cw - ow - 82, clickX + 12));
    const top = Math.max(36, Math.min(ch - oh - 34, clickY - oh / 2));
    overlay.style.left = `${left}px`;
    overlay.style.top = `${top}px`;

    refreshClickOrderOverlayLabels();
    drawChart();
  }

  function submitClickChartOrder(side) {
    if (!clickOrderDraft) return;
    const inst = market.get(clickOrderDraft.symbol);
    if (!inst) return;
    const lots = Math.max(1, Math.min(100, Math.floor(Number(document.getElementById("ccoLotsInput")?.value) || 1)));
    const product = document.getElementById("ccoProductSelect")?.value || "INTRADAY";
    const px = clickOrderDraft.price;
    const isBuy = side === "BUY";
    const isLimit = isBuy ? px <= inst.ltp : px >= inst.ltp;
    const orderType = isLimit ? "LIMIT" : "SL_MARKET";

    const res = placeOrder({
      symbol: clickOrderDraft.symbol,
      side,
      product,
      orderType,
      lots,
      limitPrice: isLimit ? px : null,
      triggerPrice: isLimit ? null : px,
      stopLoss: null,
      target: null,
    });
    if (!res.ok) {
      showToast(res.error || "Order rejected", "error");
    } else {
      closeClickOrderOverlay();
    }
  }

  // =========================================================================
  // 9B. INDICES STOP CHART (REAL-TIME CUMULATIVE OI STRIKE WALLS)
  // =========================================================================
  async function loadIndicesStopChart(indexKey = iscState.selectedIndex, force = false) {
    const cleanKey = ["NIFTY", "BANKNIFTY", "FINNIFTY", "MIDCPNIFTY"].includes(indexKey) ? indexKey : "NIFTY";
    iscState.selectedIndex = cleanKey;
    document.querySelectorAll("#iscIndexPills .pill").forEach((p) => {
      p.classList.toggle("active", p.dataset.iscIdx === cleanKey);
    });

    if (!force && iscState.snapshot && iscState.snapshot.underlyingKey === cleanKey && Date.now() - iscState.lastFetchedAt < 12000) {
      renderIndicesStopChart();
      return;
    }

    const cfg = getOcConfig(cleanKey);
    const reqId = ++iscState.requestSeq;
    iscState.isLoading = true;
    const badge = document.getElementById("iscFeedBadge");
    if (badge) badge.textContent = "SYNCING OI…";

    const nseUrl = `https://www.nseindia.com/api/option-chain-indices?symbol=${encodeURIComponent(cfg.nseSym)}`;
    let snap = null;
    try {
      const json = await fetchJsonWithCorsRelay(nseUrl, 4500);
      snap = parseNseOptionChainPayload(json, cfg, null);
    } catch (_) {
      snap = null;
    }
    if (!snap) {
      const spotInfo = await resolveLiveSpotForUnderlying(cfg);
      snap = buildSpotAnchoredOptionChain(cfg, spotInfo.price, spotInfo.isLive, null);
    }

    if (reqId !== iscState.requestSeq) return;
    iscState.isLoading = false;
    iscState.snapshot = snap;
    iscState.lastFetchedAt = Date.now();
    renderIndicesStopChart();
  }

  function tickIndicesStopChartLive() {
    const snap = iscState.snapshot;
    if (!snap || !Array.isArray(snap.rows) || snap.rows.length === 0) return;
    const cfg = getOcConfig(snap.underlyingKey);
    const inst = cfg.marketSym ? market.get(cfg.marketSym) : null;
    if (inst && Number.isFinite(inst.ltp) && inst.ltp > 0) {
      const prevSpot = snap.spotPrice || inst.ltp;
      const move = inst.ltp - prevSpot;
      snap.spotPrice = inst.ltp;
      snap.atmStrike = Math.round(inst.ltp / cfg.strikeStep) * cfg.strikeStep;
      // Nudge cumulative OI strike changes smoothly with live spot movement when using live-spot-anchored chain
      if (snap.source !== "NSE_LIVE" && Math.abs(move) > 0) {
        snap.rows.forEach((r) => {
          const dist = Math.abs(r.strike - snap.atmStrike) / cfg.strikeStep;
          if (dist <= 5) {
            const weight = Math.max(0.2, 1 - dist * 0.14);
            const delta = Math.round(move * 65 * weight);
            if (r.strike >= snap.atmStrike) {
              r.call.chgOi = Math.round((r.call.chgOi || 0) - delta * 0.6);
              r.call.oi = Math.max(1000, (r.call.oi || 0) - Math.round(delta * 0.3));
            }
            if (r.strike <= snap.atmStrike) {
              r.put.chgOi = Math.round((r.put.chgOi || 0) + delta * 0.7);
              r.put.oi = Math.max(1000, (r.put.oi || 0) + Math.round(delta * 0.35));
            }
          }
        });
      }
      if (currentTab === "chart") renderIndicesStopChart();
    }
  }

  function renderIndicesStopChart() {
    const barsEl = document.getElementById("indicesStopChartBars");
    const kpiEl = document.getElementById("iscKpiStrip");
    const alertEl = document.getElementById("iscReversalAlert");
    const badgeEl = document.getElementById("iscFeedBadge");
    if (!barsEl || !kpiEl || !alertEl) return;

    const snap = iscState.snapshot;
    if (!snap || !Array.isArray(snap.rows) || snap.rows.length === 0) {
      barsEl.innerHTML = `<div class="empty-state" style="padding:14px;">Loading real-time NSE cumulative OI strike walls…</div>`;
      return;
    }

    if (badgeEl) {
      badgeEl.textContent = snap.source === "NSE_LIVE" ? "● LIVE NSE OI" : (snap.isLive ? "● LIVE SPOT OI" : "SIM OI");
      badgeEl.className = `feed-tag ${snap.isLive || snap.source === "NSE_LIVE" ? "live" : "sim"}`;
    }

    const cfg = getOcConfig(snap.underlyingKey);
    const atmIdx = snap.rows.reduce((bestIdx, r, idx) => {
      return Math.abs(r.strike - snap.spotPrice) < Math.abs(snap.rows[bestIdx].strike - snap.spotPrice) ? idx : bestIdx;
    }, 0);
    const start = Math.max(0, atmIdx - 5);
    const end = Math.min(snap.rows.length, atmIdx + 6);
    const focusedRows = snap.rows.slice(start, end).sort((a, b) => b.strike - a.strike);

    let cumCallOi = 0;
    let cumPutOi = 0;
    let cumCallChg = 0;
    let cumPutChg = 0;
    let resWall = focusedRows[0];
    let supWall = focusedRows[0];

    focusedRows.forEach((r) => {
      const cOi = r.call?.oi || 0;
      const pOi = r.put?.oi || 0;
      const cChg = r.call?.chgOi || 0;
      const pChg = r.put?.chgOi || 0;
      cumCallOi += cOi;
      cumPutOi += pOi;
      cumCallChg += cChg;
      cumPutChg += pChg;
      if (cOi > (resWall?.call?.oi || 0)) resWall = r;
      if (pOi > (supWall?.put?.oi || 0)) supWall = r;
    });

    const pcr = cumCallOi > 0 ? cumPutOi / cumCallOi : 1;
    const netDeltaOi = cumPutChg - cumCallChg; // positive = put writers defending support (bullish)
    const distToResPct = resWall ? ((resWall.strike - snap.spotPrice) / Math.max(1, snap.spotPrice)) * 100 : 99;
    const distToSupPct = supWall ? ((snap.spotPrice - supWall.strike) / Math.max(1, snap.spotPrice)) * 100 : 99;

    // Trend Reversal / Stop-Hunt Alert Logic
    let alertClass = "";
    let alertText = "";
    if (resWall && Math.abs(distToResPct) <= 0.35 && (resWall.call?.chgOi || 0) > 0) {
      alertClass = "bear";
      alertText = `⚠ Resistance Wall Reversal Alert: ${cfg.label} Spot (${snap.spotPrice.toFixed(1)}) is within ${Math.abs(distToResPct).toFixed(2)}% of heavy Call OI Wall at ${resWall.strike.toLocaleString("en-IN")} (+${fmtCompactInt(resWall.call.chgOi)} ΔOI). Watch for rejection / bearish reversal.`;
    } else if (supWall && Math.abs(distToSupPct) <= 0.35 && (supWall.put?.chgOi || 0) > 0) {
      alertClass = "bull";
      alertText = `▲ Support Wall Bounce Alert: ${cfg.label} Spot (${snap.spotPrice.toFixed(1)}) is testing major Put OI Wall at ${supWall.strike.toLocaleString("en-IN")} (+${fmtCompactInt(supWall.put.chgOi)} ΔOI). Watch for bullish reversal / stop-hunt bounce.`;
    } else if (resWall && distToResPct <= 0.25 && (resWall.call?.chgOi || 0) < 0) {
      alertClass = "warn";
      alertText = `⚡ Short-Covering Breakout Watch: Call writers unwinding (${fmtCompactInt(resWall.call.chgOi)}) at ${resWall.strike.toLocaleString("en-IN")} wall — upside squeeze possible.`;
    } else if (netDeltaOi > 0 && pcr >= 1.05) {
      alertClass = "bull";
      alertText = `▲ Bullish OI Wall Bias: Cumulative Put ΔOI (${cumPutChg >= 0 ? "+" : ""}${fmtCompactInt(cumPutChg)}) outpaces Call ΔOI (${cumCallChg >= 0 ? "+" : ""}${fmtCompactInt(cumCallChg)}) • Support ${supWall.strike.toLocaleString("en-IN")} → Resistance ${resWall.strike.toLocaleString("en-IN")}.`;
    } else if (netDeltaOi < 0 && pcr <= 0.95) {
      alertClass = "bear";
      alertText = `▼ Bearish OI Wall Bias: Heavy Call writing (${cumCallChg >= 0 ? "+" : ""}${fmtCompactInt(cumCallChg)} ΔOI) capping rallies near ${resWall.strike.toLocaleString("en-IN")} • Support sits at ${supWall.strike.toLocaleString("en-IN")}.`;
    } else {
      alertClass = "";
      alertText = `↔ Range-Bound Walls: ${cfg.label} trading between Put Support Wall ${supWall.strike.toLocaleString("en-IN")} and Call Resistance Wall ${resWall.strike.toLocaleString("en-IN")} (PCR ${pcr.toFixed(2)}).`;
    }
    alertEl.className = `isc-reversal-banner ${alertClass}`;
    alertEl.textContent = alertText;

    kpiEl.innerHTML = `
      <div class="isc-kpi">
        <div class="isc-kpi-label">${esc(cfg.label)} Spot • Expiry ${esc(snap.expiry)}</div>
        <div class="isc-kpi-val mono">${snap.spotPrice.toLocaleString("en-IN", { maximumFractionDigits: 2 })}</div>
        <div class="isc-kpi-sub">ATM Strike: ${snap.atmStrike.toLocaleString("en-IN")}</div>
      </div>
      <div class="isc-kpi">
        <div class="isc-kpi-label">Resistance Wall (Peak Call OI)</div>
        <div class="isc-kpi-val mono text-neg">${resWall.strike.toLocaleString("en-IN")}</div>
        <div class="isc-kpi-sub">OI ${fmtCompactInt(resWall.call.oi)} • ΔOI ${resWall.call.chgOi >= 0 ? "+" : ""}${fmtCompactInt(resWall.call.chgOi)}</div>
      </div>
      <div class="isc-kpi">
        <div class="isc-kpi-label">Support Wall (Peak Put OI)</div>
        <div class="isc-kpi-val mono text-pos">${supWall.strike.toLocaleString("en-IN")}</div>
        <div class="isc-kpi-sub">OI ${fmtCompactInt(supWall.put.oi)} • ΔOI ${supWall.put.chgOi >= 0 ? "+" : ""}${fmtCompactInt(supWall.put.chgOi)}</div>
      </div>
      <div class="isc-kpi">
        <div class="isc-kpi-label">Cumulative ΔOI (Put − Call)</div>
        <div class="isc-kpi-val mono ${netDeltaOi >= 0 ? "text-pos" : "text-neg"}">${netDeltaOi >= 0 ? "+" : ""}${fmtCompactInt(netDeltaOi)}</div>
        <div class="isc-kpi-sub">PCR ${pcr.toFixed(2)} • Cum Put ${fmtCompactInt(cumPutOi)} vs Call ${fmtCompactInt(cumCallOi)}</div>
      </div>
    `;

    const maxOi = Math.max(1, ...focusedRows.flatMap((r) => [r.call?.oi || 0, r.put?.oi || 0]));

    barsEl.innerHTML = focusedRows.map((r) => {
      const putOi = r.put?.oi || 0;
      const callOi = r.call?.oi || 0;
      const putChg = r.put?.chgOi || 0;
      const callChg = r.call?.chgOi || 0;
      const putPct = Math.max(2, Math.round((putOi / maxOi) * 100));
      const callPct = Math.max(2, Math.round((callOi / maxOi) * 100));
      const isAtm = r.strike === snap.atmStrike;
      const isRes = resWall && r.strike === resWall.strike;
      const isSup = supWall && r.strike === supWall.strike;
      const rowCls = [
        "isc-strike-row",
        isAtm ? "is-atm" : "",
        isRes ? "is-res-wall" : "",
        isSup ? "is-sup-wall" : "",
      ].filter(Boolean).join(" ");

      const tagHtml = isRes
        ? `<span class="isc-wall-tag res">RES WALL</span>`
        : isSup
          ? `<span class="isc-wall-tag sup">SUP WALL</span>`
          : isAtm
            ? `<span class="isc-wall-tag atm">ATM SPOT</span>`
            : "";

      return `
        <div class="${rowCls}" data-isc-strike="${r.strike}" data-isc-symbol="${esc(cfg.marketSym || cfg.key)}" title="Click to place order at ${r.strike}">
          <div class="isc-side-col put-side">
            <div class="isc-oi-meta put-meta mono">
              <span>${fmtCompactInt(putOi)}</span>
              <span class="${putChg >= 0 ? "isc-delta-pos" : "isc-delta-neg"}">${putChg >= 0 ? "+" : ""}${fmtCompactInt(putChg)}</span>
            </div>
            <div class="isc-bar-track put-track">
              <div class="isc-bar-fill put" style="width:${putPct}%"></div>
            </div>
          </div>
          <div class="isc-strike-center mono">
            <span>${r.strike.toLocaleString("en-IN")}</span>
            ${tagHtml}
          </div>
          <div class="isc-side-col call-side">
            <div class="isc-bar-track">
              <div class="isc-bar-fill call" style="width:${callPct}%"></div>
            </div>
            <div class="isc-oi-meta call-meta mono">
              <span>${fmtCompactInt(callOi)}</span>
              <span class="${callChg >= 0 ? "isc-delta-neg" : "isc-delta-pos"}">${callChg >= 0 ? "+" : ""}${fmtCompactInt(callChg)}</span>
            </div>
          </div>
        </div>
      `;
    }).join("");
  }

  // =========================================================================
  // 10. UI RENDERERS
  // =========================================================================
  function renderTopMetrics() {
    const usedMargin = getUsedMargin();
    const unrealised = getTotalUnrealisedPnl();
    const availMargin = state.capital + unrealised - usedMargin;

    document.getElementById("metricCapital").textContent = fmtInr(state.capital);
    document.getElementById("metricAvailMargin").textContent = fmtInr(availMargin);

    const unrEl = document.getElementById("metricUnrealised");
    unrEl.textContent = fmtInr(unrealised, true);
    unrEl.className = `metric-value mono ${unrealised >= 0 ? "text-pos" : "text-neg"}`;

    const realEl = document.getElementById("metricRealised");
    realEl.textContent = fmtInr(state.realisedPnl, true);
    realEl.className = `metric-value mono ${state.realisedPnl >= 0 ? "text-pos" : "text-neg"}`;

    document.getElementById("signalsBadge").textContent = String(activeSignals.length);
    document.getElementById("positionsBadge").textContent = String(state.positions.length);
    document.getElementById("ordersBadge").textContent = String(state.orders.filter((o) => o.status === "PENDING").length);
    document.getElementById("activeSigCount").textContent = String(activeSignals.length);
    document.getElementById("historySigCount").textContent = String(state.signalRecords.length);
    document.getElementById("capitalLedgerCount").textContent = String(state.capitalLedger.length);

    // Notification button state
    const notifBtn = document.getElementById("toggleNotifBtn");
    notifBtn.textContent = state.notificationsEnabled ? "🔔 Alerts On" : "🔕 Alerts";
    document.getElementById("signalNotifToggle").checked = Boolean(state.notificationsEnabled && state.signalNotificationsEnabled);
  }

  function renderWatchlist() {
    const tbody = document.getElementById("watchlistBody");
    const q = currentSearch.trim().toLowerCase();
    const rows = Array.from(market.values()).filter((inst) => {
      if (currentSegmentFilter !== "ALL" && inst.segment !== currentSegmentFilter) return false;
      if (q && !inst.symbol.toLowerCase().includes(q) && !inst.name.toLowerCase().includes(q)) return false;
      return true;
    });

    if (rows.length === 0) {
      tbody.innerHTML = `<tr><td colspan="7" class="empty-state">No instruments match your filter.</td></tr>`;
      return;
    }

    tbody.innerHTML = rows.map((inst) => {
      const chg = inst.ltp - inst.prevClose;
      const pct = inst.prevClose > 0 ? (chg / inst.prevClose) * 100 : 0;
      const cls = chg >= 0 ? "text-pos" : "text-neg";
      return `
        <tr>
          <td>
            <div class="sym-cell">
              <div class="sym-title-row">
                <span class="sym-name">${esc(inst.symbol)}</span>
                <span class="seg-badge ${esc(inst.segment)}">${esc(inst.segment)}</span>
                <span class="lot-chip">LOT ${inst.lotSize}</span>
              </div>
              <span class="sym-sub">${esc(inst.name)}</span>
            </div>
          </td>
          <td><span class="feed-tag ${inst.isLive ? "live" : "sim"}">${inst.isLive ? "● LIVE" : "SIM"}</span></td>
          <td><span class="seg-badge">${esc(inst.type)}</span></td>
          <td class="num mono"><strong>${fmtPrice(inst.ltp, inst.currency)}</strong></td>
          <td class="num mono ${cls}">${chg >= 0 ? "+" : ""}${chg.toFixed(2)} (${pct >= 0 ? "+" : ""}${pct.toFixed(2)}%)</td>
          <td class="num mono sym-sub">${fmtPrice(inst.high, inst.currency)} / ${fmtPrice(inst.low, inst.currency)}</td>
          <td class="num">
            <div class="action-cell">
              <button class="btn btn-buy btn-xs" data-action="trade" data-symbol="${esc(inst.symbol)}" data-side="BUY">Buy</button>
              <button class="btn btn-sell btn-xs" data-action="trade" data-symbol="${esc(inst.symbol)}" data-side="SELL">Sell</button>
              ${resolveOptionChainUnderlying(inst.symbol) ? `<button class="btn btn-ghost btn-xs" data-action="option-chain" data-symbol="${esc(inst.symbol)}" title="Open Option Chain">OC</button>` : ""}
              <button class="btn btn-ghost btn-xs" data-action="chart" data-symbol="${esc(inst.symbol)}">Chart</button>
            </div>
          </td>
        </tr>
      `;
    }).join("");
  }

  function renderSignals() {
    // 1. Accuracy strip
    const stats = computeSignalAccuracy();
    document.getElementById("signalAccuracyStrip").innerHTML = `
      <div class="ind-card"><div class="ind-card-label">Signal Accuracy</div><div class="ind-card-val mono ${stats.accuracy >= 55 ? "text-pos" : "text-warn"}">${stats.accuracy.toFixed(1)}%</div></div>
      <div class="ind-card"><div class="ind-card-label">Target 1 Hits</div><div class="ind-card-val mono text-pos">${stats.t1}</div></div>
      <div class="ind-card"><div class="ind-card-label">Target 2 Hits</div><div class="ind-card-val mono text-pos">${stats.t2}</div></div>
      <div class="ind-card"><div class="ind-card-label">Stop Loss Hits</div><div class="ind-card-val mono text-neg">${stats.sl}</div></div>
      <div class="ind-card"><div class="ind-card-label">Expired Signals</div><div class="ind-card-val mono text-warn">${stats.expired}</div></div>
      <div class="ind-card"><div class="ind-card-label">Tracked Total</div><div class="ind-card-val mono">${stats.total}</div></div>
    `;

    // 2. Active signals grid
    const filtered = activeSignals.filter((s) => {
      if (currentSignalDir !== "ALL" && s.direction !== currentSignalDir) return false;
      if (currentSignalCategory === "BTST_STBT") return s.isBtst;
      if (currentSignalCategory !== "ALL" && s.category !== currentSignalCategory) return false;
      return true;
    });

    const grid = document.getElementById("signalsGrid");
    if (filtered.length === 0) {
      grid.innerHTML = `<div class="empty-state">No active signals in this category right now. Signals auto-archive on SL/Target hit to reduce noise. Click Rescan to refresh.</div>`;
    } else {
      grid.innerHTML = filtered.map((s) => {
        const inst = market.get(s.symbol);
        const cur = inst ? inst.currency : "₹";
        const ltp = inst ? inst.ltp : s.entry;
        return `
          <div class="signal-card ${s.isBtst ? "btst-card" : ""}">
            <div class="signal-head">
              <div>
                <div class="sym-title-row">
                  <span class="sym-name">${esc(s.symbol)}</span>
                  <span class="seg-badge ${esc(s.segment)}">${esc(s.segment)}</span>
                  <span class="lot-chip">LOT ${s.lotSize}</span>
                </div>
                <div class="sym-sub">${esc(s.strategy)} • Live LTP: <span class="mono">${fmtPrice(ltp, cur)}</span></div>
              </div>
              <span class="status-badge status-${esc(s.direction)}">${esc(s.direction)} • ${s.confidence}%</span>
            </div>

            <div class="signal-levels mono">
              <div><div class="sig-lvl-label">Entry</div><div class="sig-lvl-val">${fmtPrice(s.entry, cur)}</div></div>
              <div><div class="sig-lvl-label">SL</div><div class="sig-lvl-val text-neg">${fmtPrice(s.sl, cur)}</div></div>
              <div><div class="sig-lvl-label">Target 1</div><div class="sig-lvl-val text-pos">${fmtPrice(s.t1, cur)}</div></div>
              <div><div class="sig-lvl-label">Target 2</div><div class="sig-lvl-val text-pos">${fmtPrice(s.t2, cur)}</div></div>
            </div>

            <div class="signal-reasons">
              ${s.reasons.map((r) => `<span class="reason-tag">${esc(r)}</span>`).join("")}
            </div>

            <div class="signal-footer">
              <span class="sym-sub">Valid till ${fmtIstTime(s.expiresAt)} IST</span>
              <div class="action-cell">
                <button class="btn btn-ghost btn-xs" data-action="chart" data-symbol="${esc(s.symbol)}">Chart</button>
                <button class="btn ${s.direction === "LONG" ? "btn-buy" : "btn-sell"} btn-xs" data-action="signal-trade" data-sig-id="${esc(s.id)}">
                  ${s.isBtst ? `Trade ${s.strategy}` : `Paper ${s.direction}`}
                </button>
              </div>
            </div>
          </div>
        `;
      }).join("");
    }

    // 3. Signal Performance & History table
    const histBody = document.getElementById("signalHistoryBody");
    if (state.signalRecords.length === 0) {
      histBody.innerHTML = `<tr><td colspan="8" class="empty-state">No completed signal records yet. Once an active signal hits Target 1, Target 2, Stop Loss, or Expires, it will appear here automatically.</td></tr>`;
    } else {
      histBody.innerHTML = state.signalRecords.map((r) => {
        const inst = market.get(r.symbol);
        const cur = inst ? inst.currency : "₹";
        const label = r.outcome === "HIT_T2" ? "TARGET 2 HIT" : r.outcome === "HIT_T1" ? "TARGET 1 HIT" : r.outcome === "HIT_SL" ? "SL HIT" : "EXPIRED";
        return `
          <tr>
            <td><strong>${esc(r.symbol)}</strong> <span class="seg-badge">${esc(r.category)}</span></td>
            <td>${esc(r.strategy)}</td>
            <td><span class="status-badge status-${esc(r.direction)}">${esc(r.direction)}</span></td>
            <td class="num mono">${fmtPrice(r.entry, cur)}</td>
            <td class="num mono sym-sub">${fmtPrice(r.sl, cur)} / ${fmtPrice(r.t1, cur)} / ${fmtPrice(r.t2, cur)}</td>
            <td class="num mono">${fmtPrice(r.closePrice, cur)}</td>
            <td><span class="status-badge status-${esc(r.outcome)}">${label}</span></td>
            <td class="mono sym-sub">${fmtIstDateTime(r.closedAt)}</td>
          </tr>
        `;
      }).join("");
    }
  }

  function renderPositions() {
    const tbody = document.getElementById("positionsBody");
    if (state.positions.length === 0) {
      tbody.innerHTML = `<tr><td colspan="9" class="empty-state">No open positions. Place an order from Watchlist, Chart, or Signals.</td></tr>`;
      return;
    }

    tbody.innerHTML = state.positions.map((pos) => {
      const inst = market.get(pos.symbol) || { currency: "₹", ltp: pos.avgEntry, segment: "NSE", type: "EQUITY" };
      const pnl = getPositionPnl(pos);
      const cls = pnl >= 0 ? "text-pos" : "text-neg";
      const sqInfo = getIntradaySquareOffInfo(inst);
      return `
        <tr>
          <td>
            <div class="sym-cell">
              <div class="sym-title-row">
                <span class="sym-name">${esc(pos.symbol)}</span>
                <span class="lot-chip">LOT ${pos.lotSize}</span>
              </div>
              <span class="sym-sub">${pos.product === "INTRADAY" ? `Auto close: ${sqInfo.label}` : "Carry Forward / Overnight"}</span>
            </div>
          </td>
          <td><span class="seg-badge">${pos.product === "INTRADAY" ? "INTRADAY" : "CARRY FWD"}</span></td>
          <td><span class="status-badge status-${esc(pos.side)}">${esc(pos.side)}</span></td>
          <td class="num mono"><strong>${fmtQtyLots(pos.qty, pos.lotSize)}</strong></td>
          <td class="num mono">${fmtPrice(pos.avgEntry, inst.currency)}</td>
          <td class="num mono">${fmtPrice(inst.ltp, inst.currency)}</td>
          <td class="num mono sym-sub">
            SL: ${pos.stopLoss ? fmtPrice(pos.stopLoss, inst.currency) : "--"}<br/>
            Tgt: ${pos.target ? fmtPrice(pos.target, inst.currency) : "--"}
          </td>
          <td class="num mono ${cls}"><strong>${fmtInr(pnl, true)}</strong></td>
          <td class="num">
            <div class="action-cell">
              <button class="btn btn-primary btn-xs" data-action="average-pos" data-pos-id="${esc(pos.id)}">＋ Average</button>
              <button class="btn btn-ghost btn-xs" data-action="edit-sl" data-pos-id="${esc(pos.id)}">SL/Tgt</button>
              ${pos.product === "INTRADAY" ? `<button class="btn btn-ghost btn-xs" data-action="convert-cf" data-pos-id="${esc(pos.id)}">→ CF</button>` : ""}
              <button class="btn btn-danger btn-xs" data-action="exit-pos" data-pos-id="${esc(pos.id)}">Exit</button>
            </div>
          </td>
        </tr>
      `;
    }).join("");
  }

  function renderOrders() {
    const tbody = document.getElementById("ordersBody");
    const statusRows = state.orders.filter((o) => currentOrderFilter === "ALL" || o.status === currentOrderFilter);
    const rows = tableRows("orders", statusRows);
    syncSortHeaders("orders");

    if (rows.length === 0) {
      const searching = tableViews.orders.filter;
      tbody.innerHTML = `<tr><td colspan="8" class="empty-state">${searching ? "No orders match the search." : "No orders found in this filter."}</td></tr>`;
      return;
    }

    tbody.innerHTML = rows.map((o) => {
      const inst = market.get(o.symbol) || { currency: "₹", lotSize: o.lotSize || 1 };
      const priceText = o.fillPrice != null
        ? fmtPrice(o.fillPrice, inst.currency)
        : (o.limitPrice ? `Lmt ${fmtPrice(o.limitPrice, inst.currency)}` : "") +
          (o.triggerPrice ? ` Trig ${fmtPrice(o.triggerPrice, inst.currency)}` : "");
      const chargeText = o.charges
        ? `${fmtInr(o.charges.total)}<div class="sym-sub">Brok ${fmtInr(o.charges.brokerage)} • Tax ${fmtInr(o.charges.total - o.charges.brokerage)}</div>`
        : "--";

      return `
        <tr>
          <td class="mono sym-sub">${fmtIstTime(o.createdAt)}</td>
          <td><strong>${esc(o.symbol)}</strong> <span class="seg-badge">${o.product === "INTRADAY" ? "MIS" : "NRML"}</span></td>
          <td><span class="status-badge status-${esc(o.side)}">${esc(o.side)}</span> <span class="sym-sub">${esc(o.orderType)}</span></td>
          <td class="num mono">${fmtQtyLots(o.qty, o.lotSize || inst.lotSize)}</td>
          <td class="num mono">${priceText || "MARKET"}</td>
          <td class="num mono">${chargeText}</td>
          <td><span class="status-badge status-${esc(o.status)}">${esc(o.status)}</span></td>
          <td class="num">
            ${o.status === "PENDING" ? `
              <div class="action-cell">
                <button class="btn btn-primary btn-xs" data-action="modify-order" data-order-id="${esc(o.id)}">Edit</button>
                <button class="btn btn-danger btn-xs" data-action="cancel-order" data-order-id="${esc(o.id)}">Cancel</button>
              </div>
            ` : `<span class="sym-sub">—</span>`}
          </td>
        </tr>
      `;
    }).join("");
  }

  function renderJournal() {
    const trades = state.journal;
    const totalGross = trades.reduce((s, t) => s + (t.grossPnl || 0), 0);
    const totalCharges = trades.reduce((s, t) => s + (t.charges?.total || 0), 0);
    const totalNet = trades.reduce((s, t) => s + (t.netPnl || 0), 0);
    const wins = trades.filter((t) => t.netPnl > 0);
    const losses = trades.filter((t) => t.netPnl < 0);
    const winRate = trades.length > 0 ? (wins.length / trades.length) * 100 : 0;
    const grossWins = wins.reduce((s, t) => s + t.netPnl, 0);
    const grossLosses = Math.abs(losses.reduce((s, t) => s + t.netPnl, 0));
    const pf = grossLosses > 0 ? (grossWins / grossLosses).toFixed(2) : (grossWins > 0 ? "∞" : "0.00");

    document.getElementById("journalSummary").innerHTML = `
      <div class="ind-card"><div class="ind-card-label">Net Realised P&amp;L</div><div class="ind-card-val mono ${totalNet >= 0 ? "text-pos" : "text-neg"}">${fmtInr(totalNet, true)}</div></div>
      <div class="ind-card"><div class="ind-card-label">Gross P&amp;L</div><div class="ind-card-val mono ${totalGross >= 0 ? "text-pos" : "text-neg"}">${fmtInr(totalGross, true)}</div></div>
      <div class="ind-card"><div class="ind-card-label">Total Charges &amp; Taxes</div><div class="ind-card-val mono text-warn">${fmtInr(totalCharges)}</div></div>
      <div class="ind-card"><div class="ind-card-label">Win Rate</div><div class="ind-card-val mono">${winRate.toFixed(1)}% (${wins.length}/${trades.length})</div></div>
      <div class="ind-card"><div class="ind-card-label">Profit Factor</div><div class="ind-card-val mono">${pf}</div></div>
    `;

    const tbody = document.getElementById("journalBody");
    // The summary above covers every trade; only the table is sorted and searched.
    const shownTrades = tableRows("journal", trades);
    syncSortHeaders("journal");
    if (trades.length === 0) {
      tbody.innerHTML = `<tr><td colspan="8" class="empty-state">No closed trades recorded yet.</td></tr>`;
    } else if (shownTrades.length === 0) {
      tbody.innerHTML = `<tr><td colspan="8" class="empty-state">No trades match the search.</td></tr>`;
    } else {
      tbody.innerHTML = shownTrades.map((t) => {
        const inst = market.get(t.symbol) || { currency: "₹", lotSize: t.lotSize || 1 };
        const c = t.charges || { brokerage: 0, stt: 0, exchangeTxn: 0, sebi: 0, stampDuty: 0, gst: 0, total: 0 };
        return `
          <tr>
            <td class="mono sym-sub">${fmtIstDateTime(t.closedAt)}<br/>${esc(t.reason || "")}</td>
            <td><strong>${esc(t.symbol)}</strong></td>
            <td><span class="status-badge status-${esc(t.side)}">${esc(t.side)}</span><div class="sym-sub mono">${fmtQtyLots(t.qty, t.lotSize || inst.lotSize)}</div></td>
            <td class="num mono">${fmtPrice(t.entryPrice, inst.currency)} → ${fmtPrice(t.exitPrice, inst.currency)}</td>
            <td class="num mono ${t.grossPnl >= 0 ? "text-pos" : "text-neg"}">${fmtInr(t.grossPnl, true)}</td>
            <td class="num mono">
              <details class="charges-details">
                <summary>${fmtInr(c.total)} ▾</summary>
                <div class="charges-breakdown-box">
                  <div><span>Brokerage</span><span>${fmtInr(c.brokerage)}</span></div>
                  <div><span>STT / CTT</span><span>${fmtInr(c.stt)}</span></div>
                  <div><span>Exchange Txn</span><span>${fmtInr(c.exchangeTxn)}</span></div>
                  <div><span>SEBI Fees</span><span>${fmtInr(c.sebi)}</span></div>
                  <div><span>Stamp Duty</span><span>${fmtInr(c.stampDuty)}</span></div>
                  <div><span>GST (18%)</span><span>${fmtInr(c.gst)}</span></div>
                </div>
              </details>
            </td>
            <td class="num mono ${t.netPnl >= 0 ? "text-pos" : "text-neg"}"><strong>${fmtInr(t.netPnl, true)}</strong></td>
            <td><input class="note-input" data-note-id="${esc(t.id)}" value="${esc(t.note || "")}" placeholder="Add note..." /></td>
          </tr>
        `;
      }).join("");
    }

    // Capital Ledger
    const capBody = document.getElementById("capitalLedgerBody");
    if (state.capitalLedger.length === 0) {
      capBody.innerHTML = `<tr><td colspan="5" class="empty-state">No capital adjustments yet.</td></tr>`;
    } else {
      capBody.innerHTML = state.capitalLedger.map((entry) => `
        <tr>
          <td class="mono sym-sub">${fmtIstDateTime(entry.time)}</td>
          <td><span class="status-badge status-${esc(entry.type)}">${esc(entry.type)}</span></td>
          <td class="num mono ${entry.type === "ADD" ? "text-pos" : entry.type === "REDUCE" ? "text-neg" : ""}">
            ${entry.type === "ADD" ? "+" : entry.type === "REDUCE" ? "-" : ""}${fmtInr(entry.amount)}
          </td>
          <td class="num mono"><strong>${fmtInr(entry.balanceAfter)}</strong></td>
          <td>${esc(entry.note || "")}</td>
        </tr>
      `).join("");
    }
    renderChartPerformanceTab();
  }

  function computeInstrumentJournalMetrics(symbol) {
    const cleanSym = String(symbol || "").trim().toUpperCase();
    const matched = (state.journal || []).filter(
      (t) => String(t.symbol || "").trim().toUpperCase() === cleanSym
    );
    const total = matched.length;
    if (total === 0) {
      return {
        symbol: cleanSym,
        total: 0,
        wins: 0,
        losses: 0,
        breakevens: 0,
        winRate: 0,
        profitFactor: null,
        expectancy: 0,
        avgWin: 0,
        avgLoss: 0,
        payoffRatio: null,
        netPnl: 0,
        grossPnl: 0,
        totalCharges: 0,
        bestTrade: 0,
        worstTrade: 0,
        longTrades: 0,
        longWins: 0,
        longNetPnl: 0,
        shortTrades: 0,
        shortWins: 0,
        shortNetPnl: 0,
        equityCurve: [],
        trades: [],
      };
    }

    const wins = matched.filter((t) => (t.netPnl || 0) > 0);
    const losses = matched.filter((t) => (t.netPnl || 0) < 0);
    const breakevens = total - wins.length - losses.length;
    const netPnl = matched.reduce((s, t) => s + (t.netPnl || 0), 0);
    const grossPnl = matched.reduce((s, t) => s + (t.grossPnl || 0), 0);
    const totalCharges = matched.reduce((s, t) => s + (t.charges?.total || 0), 0);
    const grossProfit = wins.reduce((s, t) => s + (t.netPnl || 0), 0);
    const grossLoss = Math.abs(losses.reduce((s, t) => s + (t.netPnl || 0), 0));
    const winRate = (wins.length / total) * 100;
    const profitFactor = grossLoss > 0 ? grossProfit / grossLoss : (grossProfit > 0 ? Infinity : 0);
    const avgWin = wins.length > 0 ? grossProfit / wins.length : 0;
    const avgLoss = losses.length > 0 ? grossLoss / losses.length : 0;
    const payoffRatio = avgLoss > 0 && avgWin > 0 ? avgWin / avgLoss : (avgWin > 0 && losses.length === 0 ? Infinity : null);
    // Expectancy = (WinRate * AvgWin) - (LossRate * AvgLoss) == netPnl / total
    const expectancy = netPnl / total;
    const pnls = matched.map((t) => t.netPnl || 0);
    const bestTrade = Math.max(...pnls);
    const worstTrade = Math.min(...pnls);

    const longs = matched.filter((t) => t.side === "BUY" || t.side === "LONG");
    const shorts = matched.filter((t) => t.side === "SELL" || t.side === "SHORT");
    const longWins = longs.filter((t) => (t.netPnl || 0) > 0).length;
    const shortWins = shorts.filter((t) => (t.netPnl || 0) > 0).length;
    const longNetPnl = longs.reduce((s, t) => s + (t.netPnl || 0), 0);
    const shortNetPnl = shorts.reduce((s, t) => s + (t.netPnl || 0), 0);

    const chronological = [...matched].sort((a, b) => (a.closedAt || 0) - (b.closedAt || 0));
    const equityCurve = [0];
    let running = 0;
    chronological.forEach((t) => {
      running += (t.netPnl || 0);
      equityCurve.push(running);
    });

    return {
      symbol: cleanSym,
      total,
      wins: wins.length,
      losses: losses.length,
      breakevens,
      winRate,
      profitFactor,
      expectancy,
      avgWin,
      avgLoss,
      payoffRatio,
      netPnl,
      grossPnl,
      totalCharges,
      bestTrade,
      worstTrade,
      longTrades: longs.length,
      longWins,
      longNetPnl,
      shortTrades: shorts.length,
      shortWins,
      shortNetPnl,
      equityCurve,
      trades: matched,
    };
  }

  function renderChartPerformanceTab() {
    const metrics = computeInstrumentJournalMetrics(currentChartSymbol);
    const pill = document.getElementById("chartPerfTradeCount");
    if (pill) pill.textContent = String(metrics.total);
    const subHint = document.getElementById("chartPerfSubHint");
    if (subHint) {
      subHint.textContent = metrics.total > 0
        ? `${metrics.symbol} • ${metrics.total} closed journal ${metrics.total === 1 ? "trade" : "trades"}`
        : `${metrics.symbol} • No closed journal trades yet`;
    }

    const pane = document.getElementById("chartPerformancePane");
    if (!pane) return;

    const inst = market.get(currentChartSymbol) || { currency: "₹", lotSize: 1 };
    const edgeClass = metrics.total === 0
      ? "neutral"
      : (metrics.expectancy > 0 && (metrics.profitFactor === Infinity || metrics.profitFactor >= 1.25)
          ? "pos"
          : (metrics.expectancy >= 0 ? "warn" : "neg"));
    const edgeText = metrics.total === 0
      ? "No Closed Trades"
      : (edgeClass === "pos" ? "Positive Edge" : (edgeClass === "warn" ? "Breakeven+" : "Negative Edge"));

    if (metrics.total === 0) {
      pane.innerHTML = `
        <div class="cp-banner">
          <div>
            <div class="cp-banner-title">${esc(metrics.symbol)} Journal Performance Summary</div>
            <div class="cp-banner-sub">Win Rate, Profit Factor, and Expectancy computed directly from your closed journal ledger.</div>
          </div>
          <span class="cp-edge-pill neutral">${edgeText}</span>
        </div>
        <div class="cp-empty-card">
          <h4>No Closed Trades Recorded for ${esc(metrics.symbol)}</h4>
          <p>Close paper trades on <strong>${esc(metrics.symbol)}</strong> and this tab will automatically calculate Win Rate, Profit Factor, Expectancy per trade, Long vs Short edge, and your cumulative equity curve.</p>
          <div class="cp-empty-actions">
            <button type="button" class="btn btn-ghost btn-sm" id="cpBackToChartBtn">📈 Return to Live Chart</button>
            <button type="button" class="btn btn-buy btn-sm" id="cpPlaceTradeBtn">Trade ${esc(metrics.symbol)}</button>
          </div>
        </div>
      `;
      const backBtn = document.getElementById("cpBackToChartBtn");
      if (backBtn) backBtn.addEventListener("click", () => switchChartSubTab("live"));
      const tradeBtn = document.getElementById("cpPlaceTradeBtn");
      if (tradeBtn) tradeBtn.addEventListener("click", () => openOrderModal(currentChartSymbol, "BUY"));
      return;
    }

    const pfDisplay = metrics.profitFactor === Infinity ? "∞" : `${metrics.profitFactor.toFixed(2)}x`;
    const pfClass = (metrics.profitFactor === Infinity || metrics.profitFactor >= 1.5)
      ? "text-pos"
      : (metrics.profitFactor >= 1.0 ? "text-warn" : "text-neg");
    const wrClass = metrics.winRate >= 55 ? "text-pos" : (metrics.winRate >= 45 ? "text-warn" : "text-neg");
    const expClass = metrics.expectancy >= 0 ? "text-pos" : "text-neg";
    const payoffText = metrics.payoffRatio === null
      ? "Gross W / L"
      : (metrics.payoffRatio === Infinity ? "Payoff ∞" : `Payoff ${metrics.payoffRatio.toFixed(2)}R`);

    // Build SVG cumulative equity sparkline
    const pts = metrics.equityCurve;
    const svgW = 640;
    const svgH = 92;
    const minV = Math.min(0, ...pts);
    const maxV = Math.max(0, ...pts);
    const span = Math.max(1, maxV - minV);
    const padY = 8;
    const usableH = svgH - padY * 2;
    const yFor = (v) => padY + (1 - (v - minV) / span) * usableH;
    const zeroY = yFor(0);
    const stepX = pts.length > 1 ? svgW / (pts.length - 1) : svgW;
    const polyPts = pts.map((v, i) => `${(i * stepX).toFixed(1)},${yFor(v).toFixed(1)}`).join(" ");
    const areaPts = `0,${zeroY.toFixed(1)} ${polyPts} ${svgW},${zeroY.toFixed(1)}`;
    const strokeCol = metrics.netPnl >= 0 ? "#22c55e" : "#ef4444";
    const fillCol = metrics.netPnl >= 0 ? "rgba(34, 197, 94, 0.16)" : "rgba(239, 68, 68, 0.16)";

    const longWr = metrics.longTrades > 0 ? `${((metrics.longWins / metrics.longTrades) * 100).toFixed(0)}% WR` : "No trades";
    const shortWr = metrics.shortTrades > 0 ? `${((metrics.shortWins / metrics.shortTrades) * 100).toFixed(0)}% WR` : "No trades";

    const rowsHtml = metrics.trades.slice(0, 15).map((t) => `
      <tr>
        <td class="mono sym-sub">${fmtIstDateTime(t.closedAt)}<br/>${esc(t.reason || "")}</td>
        <td><span class="status-badge status-${esc(t.side)}">${esc(t.side)}</span><div class="sym-sub mono">${fmtQtyLots(t.qty, t.lotSize || inst.lotSize)}</div></td>
        <td class="num mono">${fmtPrice(t.entryPrice, inst.currency)} → ${fmtPrice(t.exitPrice, inst.currency)}</td>
        <td class="num mono ${t.grossPnl >= 0 ? "text-pos" : "text-neg"}">${fmtInr(t.grossPnl, true)}</td>
        <td class="num mono text-warn">${fmtInr(t.charges?.total || 0)}</td>
        <td class="num mono ${t.netPnl >= 0 ? "text-pos" : "text-neg"}"><strong>${fmtInr(t.netPnl, true)}</strong></td>
        <td class="sym-sub">${esc(t.note || "—")}</td>
      </tr>
    `).join("");

    pane.innerHTML = `
      <div class="cp-banner">
        <div>
          <div class="cp-banner-title">${esc(metrics.symbol)} Journal Performance Summary</div>
          <div class="cp-banner-sub">Derived from ${metrics.total} closed ${metrics.total === 1 ? "trade" : "trades"} in your journal ledger</div>
        </div>
        <span class="cp-edge-pill ${edgeClass}">${edgeText}</span>
      </div>

      <div class="cp-hero-grid">
        <div class="cp-hero-card">
          <span class="cp-hero-label">Win Rate</span>
          <span class="cp-hero-val mono ${wrClass}">${metrics.winRate.toFixed(1)}%</span>
          <span class="cp-hero-sub">${metrics.wins}W • ${metrics.losses}L${metrics.breakevens > 0 ? ` • ${metrics.breakevens}BE` : ""}</span>
        </div>
        <div class="cp-hero-card">
          <span class="cp-hero-label">Profit Factor</span>
          <span class="cp-hero-val mono ${pfClass}">${pfDisplay}</span>
          <span class="cp-hero-sub">${payoffText}</span>
        </div>
        <div class="cp-hero-card">
          <span class="cp-hero-label">Expectancy</span>
          <span class="cp-hero-val mono ${expClass}">${fmtInr(metrics.expectancy, true)}</span>
          <span class="cp-hero-sub">Average net P&amp;L per trade</span>
        </div>
      </div>

      <div class="cp-equity-card">
        <div class="cp-equity-head">
          <span>${esc(metrics.symbol)} Cumulative Net P&amp;L Curve</span>
          <span class="mono ${metrics.netPnl >= 0 ? "text-pos" : "text-neg"}">${fmtInr(metrics.netPnl, true)}</span>
        </div>
        <svg class="cp-equity-svg" viewBox="0 0 ${svgW} ${svgH}" preserveAspectRatio="none" role="img" aria-label="Cumulative equity curve for ${esc(metrics.symbol)}">
          <line x1="0" y1="${zeroY.toFixed(1)}" x2="${svgW}" y2="${zeroY.toFixed(1)}" stroke="rgba(148,163,184,0.35)" stroke-dasharray="4 4" stroke-width="1" />
          <polygon points="${areaPts}" fill="${fillCol}" />
          <polyline points="${polyPts}" fill="none" stroke="${strokeCol}" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </div>

      <div class="cp-breakdown-grid">
        <div class="ind-card"><div class="ind-card-label">Net Realised P&amp;L</div><div class="ind-card-val mono ${metrics.netPnl >= 0 ? "text-pos" : "text-neg"}">${fmtInr(metrics.netPnl, true)}</div></div>
        <div class="ind-card"><div class="ind-card-label">Gross P&amp;L</div><div class="ind-card-val mono ${metrics.grossPnl >= 0 ? "text-pos" : "text-neg"}">${fmtInr(metrics.grossPnl, true)}</div></div>
        <div class="ind-card"><div class="ind-card-label">Charges &amp; Taxes</div><div class="ind-card-val mono text-warn">${fmtInr(metrics.totalCharges)}</div></div>
        <div class="ind-card"><div class="ind-card-label">Avg Win</div><div class="ind-card-val mono text-pos">${fmtInr(metrics.avgWin, true)}</div></div>
        <div class="ind-card"><div class="ind-card-label">Avg Loss</div><div class="ind-card-val mono text-neg">${metrics.avgLoss > 0 ? "-" + fmtInr(metrics.avgLoss) : fmtInr(0)}</div></div>
        <div class="ind-card"><div class="ind-card-label">Best / Worst</div><div class="ind-card-val mono"><span class="${metrics.bestTrade >= 0 ? "text-pos" : "text-neg"}">${fmtInr(metrics.bestTrade, true)}</span> / <span class="${metrics.worstTrade >= 0 ? "text-pos" : "text-neg"}">${fmtInr(metrics.worstTrade, true)}</span></div></div>
      </div>

      <div class="cp-side-grid">
        <div class="cp-side-card long">
          <div>
            <div class="cp-hero-label">Long (${metrics.longTrades})</div>
            <div class="cp-hero-sub">${longWr}</div>
          </div>
          <div class="mono ${metrics.longNetPnl >= 0 ? "text-pos" : "text-neg"}"><strong>${fmtInr(metrics.longNetPnl, true)}</strong></div>
        </div>
        <div class="cp-side-card short">
          <div>
            <div class="cp-hero-label">Short (${metrics.shortTrades})</div>
            <div class="cp-hero-sub">${shortWr}</div>
          </div>
          <div class="mono ${metrics.shortNetPnl >= 0 ? "text-pos" : "text-neg"}"><strong>${fmtInr(metrics.shortNetPnl, true)}</strong></div>
        </div>
      </div>

      <div class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>Closed At (IST)</th>
              <th>Side &amp; Qty</th>
              <th class="num">Entry → Exit</th>
              <th class="num">Gross P&amp;L</th>
              <th class="num">Charges</th>
              <th class="num">Net P&amp;L</th>
              <th>Note</th>
            </tr>
          </thead>
          <tbody>${rowsHtml}</tbody>
        </table>
      </div>
    `;
  }

  function switchChartSubTab(subTab) {
    currentChartSubTab = subTab === "performance" ? "performance" : "live";
    document.querySelectorAll("#chartSubTabs .subtab-btn").forEach((b) => {
      const isAct = b.dataset.csub === currentChartSubTab;
      b.classList.toggle("active", isAct);
      b.setAttribute("aria-selected", isAct ? "true" : "false");
    });
    const livePane = document.getElementById("chartLivePane");
    const perfPane = document.getElementById("chartPerformancePane");
    if (livePane) livePane.style.display = currentChartSubTab === "live" ? "block" : "none";
    if (perfPane) perfPane.style.display = currentChartSubTab === "performance" ? "flex" : "none";
    if (currentChartSubTab === "performance") {
      renderChartPerformanceTab();
    } else {
      setTimeout(drawChart, 20);
    }
  }

  function renderAllViews() {
    renderTopMetrics();
    renderWatchlist();
    if (currentTab === "chart") {
      if (currentChartSubTab === "live") drawChart();
      renderChartPerformanceTab();
    }
    renderSignals();
    renderPositions();
    renderOrders();
    renderJournal();
  }

  // =========================================================================
  // 11. MODALS: ORDER TICKET, MODIFY PENDING, AVERAGE POS, CAPITAL, BROKER
  // =========================================================================
  function openOrderModal(symbol, side = "BUY", preset = null) {
    const inst = market.get(symbol);
    if (!inst) return;
    orderModalSymbol = symbol;
    orderModalSide = side;

    document.getElementById("orderModalTitle").textContent = `${inst.symbol} — ${inst.name}`;
    document.getElementById("orderModalSub").textContent = `LTP: ${fmtPrice(inst.ltp, inst.currency)} • ${inst.segment} ${inst.type} • Lot Size: ${inst.lotSize}`;
    document.getElementById("orderLotSizeHint").textContent = `1 lot = ${inst.lotSize} qty`;

    const sqInfo = getIntradaySquareOffInfo(inst);
    const prodSelect = document.getElementById("orderProduct");
    prodSelect.options[0].textContent = `Intraday (${sqInfo.label})`;
    prodSelect.value = preset && preset.product ? preset.product : "INTRADAY";

    document.getElementById("orderType").value = "MARKET";
    document.getElementById("orderLots").value = preset && preset.lots ? String(preset.lots) : "1";
    document.getElementById("orderLimitPrice").value = inst.ltp.toFixed(2);
    document.getElementById("orderTriggerPrice").value = inst.ltp.toFixed(2);
    document.getElementById("orderStopLoss").value = preset && preset.sl ? preset.sl.toFixed(2) : "";
    document.getElementById("orderTarget").value = preset && preset.t1 ? preset.t1.toFixed(2) : "";

    syncOrderModalUi();
    document.getElementById("orderModalBackdrop").classList.add("open");
  }

  function syncOrderModalUi() {
    const inst = market.get(orderModalSymbol);
    if (!inst) return;

    document.getElementById("sideBuyBtn").classList.toggle("active", orderModalSide === "BUY");
    document.getElementById("sideSellBtn").classList.toggle("active", orderModalSide === "SELL");
    const submitBtn = document.getElementById("submitOrderBtn");
    submitBtn.textContent = orderModalSide === "BUY" ? "Submit Buy Order" : "Submit Sell Order";
    submitBtn.className = `btn ${orderModalSide === "BUY" ? "btn-buy" : "btn-sell"}`;

    const oType = document.getElementById("orderType").value;
    document.getElementById("limitPriceGroup").style.display = (oType === "LIMIT" || oType === "SL_LIMIT") ? "flex" : "none";
    document.getElementById("triggerPriceGroup").style.display = (oType === "SL_LIMIT" || oType === "SL_MARKET") ? "flex" : "none";

    const lots = Math.max(1, Math.floor(Number(document.getElementById("orderLots").value) || 1));
    const qty = lots * inst.lotSize;
    document.getElementById("orderTotalQtyHint").textContent = `Total Qty: ${fmtQtyLots(qty, inst.lotSize)}`;

    const product = document.getElementById("orderProduct").value;
    const price = oType === "MARKET" ? inst.ltp : (Number(document.getElementById("orderLimitPrice").value) || inst.ltp);
    const margin = calculateMarginRequired(inst, qty, price, product);
    const avail = state.capital + getTotalUnrealisedPnl() - getUsedMargin();
    const ch = calculateOrderCharges(inst, orderModalSide, qty, price, product);

    document.getElementById("orderPreview").innerHTML = `
      <div class="preview-row"><span>Quantity &amp; Lot Size</span><strong class="mono">${fmtQtyLots(qty, inst.lotSize)}</strong></div>
      <div class="preview-row"><span>Est. Margin Required</span><strong class="mono ${margin > avail ? "text-neg" : ""}">${fmtInr(margin)}</strong></div>
      <div class="preview-row"><span>Available Margin</span><span class="mono">${fmtInr(avail)}</span></div>
      <div class="preview-divider"></div>
      <div class="preview-row"><span>Brokerage</span><span class="mono">${fmtInr(ch.brokerage)}</span></div>
      <div class="preview-row"><span>STT / CTT + Exchange + SEBI + Stamp</span><span class="mono">${fmtInr(ch.stt + ch.exchangeTxn + ch.sebi + ch.stampDuty)}</span></div>
      <div class="preview-row"><span>GST (18%)</span><span class="mono">${fmtInr(ch.gst)}</span></div>
      <div class="preview-row"><strong>Total Est. Order Charges &amp; Taxes</strong><strong class="mono text-warn">${fmtInr(ch.total)}</strong></div>
      ${renderRiskCheck(inst, qty, price, product)}
    `;
  }

  /**
   * Pre-trade risk check, from the engines ported out of the trader skill packs.
   * Advisory only: it reports which of your rules an order would break, it does not
   * stop you placing it. Returns the HTML block appended to the order preview.
   */
  function renderRiskCheck(inst, qty, price, product) {
    const Strategy = window.PaperPulseStrategy;
    if (!Strategy) return "";

    const slRaw = Number(document.getElementById("orderStopLoss").value);
    const tgtRaw = Number(document.getElementById("orderTarget").value);
    const stop = slRaw > 0 ? slRaw : null;
    const target = tgtRaw > 0 ? tgtRaw : null;

    const rules = Object.assign({}, state.traderRules, {
      budget: state.capital > 0 ? state.capital : DEFAULT_CAPITAL,
    });
    const held = state.positions
      .filter((p) => p.symbol === inst.symbol && p.side === "BUY")
      .reduce((a, p) => a + p.qty, 0);
    const heldValue = state.positions
      .filter((p) => p.symbol === inst.symbol)
      .reduce((a, p) => a + p.qty * (market.get(p.symbol)?.ltp || p.avgEntry) * getInrMultiplier(inst), 0);

    let res;
    try {
      res = Strategy.checkRisk({
        order: {
          symbol: inst.symbol, isBuy: orderModalSide === "BUY", quantity: qty,
          entry: price, stop: stop, target: target, isEntry: true,
        },
        rules: rules,
        account: {
          cash: state.capital,
          equity: state.capital + getTotalUnrealisedPnl(),
          holdings: { [inst.symbol]: held },
          holdingValue: { [inst.symbol]: heldValue },
        },
        day: { ordersPlaced: ordersPlacedToday(), entriesPlaced: entriesPlacedToday(), committedLoss: committedLossToday() },
        nowHHMM: istHhMm(),
      });
    } catch (e) {
      return "";
    }

    const rr = res.rewardRisk != null ? `<div class="preview-row"><span>Reward : Risk</span><strong class="mono ${res.rewardRisk >= (rules.minRewardRisk || 1) ? "text-pos" : "text-warn"}">${res.rewardRisk.toFixed(2)} : 1</strong></div>` : "";
    const loss = res.lossAtStop != null ? `<div class="preview-row"><span>Loss at Stop</span><strong class="mono text-neg">${fmtInr(res.lossAtStop)}</strong></div>` : "";
    const head = res.passed
      ? `<div class="preview-row"><strong>Risk Check</strong><strong class="mono text-pos">PASS</strong></div>`
      : `<div class="preview-row"><strong>Risk Check</strong><strong class="mono text-neg">${res.reasons.length} ISSUE${res.reasons.length === 1 ? "" : "S"}</strong></div>`;
    const list = res.reasons.length
      ? `<ul class="risk-reasons">${res.reasons.map((r) => `<li>${esc(r)}</li>`).join("")}</ul>`
      : "";
    const warn = res.warnings.length
      ? `<ul class="risk-reasons warn">${res.warnings.map((r) => `<li>${esc(r)}</li>`).join("")}</ul>`
      : "";
    const hint = (!stop && rules.requireStop === false)
      ? `<div class="hint-text">Add a stop-loss to get the loss-at-stop and reward:risk checks.</div>`
      : "";

    return `<div class="preview-divider"></div>${head}${loss}${rr}${list}${warn}${hint}`;
  }

  function istHhMm() {
    const p = getIstParts();
    return String(p.hour).padStart(2, "0") + ":" + String(p.minute).padStart(2, "0");
  }

  function startOfIstToday() {
    const p = getIstParts();
    const d = new Date();
    return d.getTime() - ((p.hour * 3600 + p.minute * 60 + p.second) * 1000);
  }

  function ordersPlacedToday() {
    const from = startOfIstToday();
    return state.orders.filter((o) => (o.createdAt || 0) >= from).length;
  }

  function entriesPlacedToday() {
    const from = startOfIstToday();
    return state.orders.filter((o) => (o.createdAt || 0) >= from && o.status === "FILLED" && o.orderType !== "AVERAGE").length;
  }

  function committedLossToday() {
    return state.positions.reduce((a, p) => {
      if (!p.stopLoss) return a;
      const risk = p.side === "BUY" ? p.avgEntry - p.stopLoss : p.stopLoss - p.avgEntry;
      return a + Math.max(0, risk) * p.qty;
    }, 0);
  }

  function openModifyOrderModal(orderId) {
    const order = state.orders.find((o) => o.id === orderId && o.status === "PENDING");
    if (!order) return;
    const inst = market.get(order.symbol);
    modifyOrderId = orderId;

    document.getElementById("modifyOrderTitle").textContent = `Modify ${order.symbol} (${order.side} ${order.orderType})`;
    document.getElementById("modifyOrderSub").textContent = `Live LTP: ${inst ? fmtPrice(inst.ltp, inst.currency) : "--"} • Lot Size: ${order.lotSize}`;
    document.getElementById("modLotHint").textContent = `1 lot = ${order.lotSize} qty`;
    document.getElementById("modOrderLots").value = String(order.lots || 1);
    document.getElementById("modOrderLimit").value = order.limitPrice != null ? order.limitPrice.toFixed(2) : "";
    document.getElementById("modOrderTrigger").value = order.triggerPrice != null ? order.triggerPrice.toFixed(2) : "";
    document.getElementById("modOrderSl").value = order.stopLoss != null ? order.stopLoss.toFixed(2) : "";
    document.getElementById("modOrderTarget").value = order.target != null ? order.target.toFixed(2) : "";

    document.getElementById("modLimitGroup").style.display = (order.orderType === "LIMIT" || order.orderType === "SL_LIMIT") ? "flex" : "none";
    document.getElementById("modTriggerGroup").style.display = (order.orderType === "SL_LIMIT" || order.orderType === "SL_MARKET") ? "flex" : "none";

    updateModifyOrderHint();
    document.getElementById("modifyOrderModalBackdrop").classList.add("open");
  }

  function updateModifyOrderHint() {
    const order = state.orders.find((o) => o.id === modifyOrderId);
    if (!order) return;
    const lots = Math.max(1, Math.floor(Number(document.getElementById("modOrderLots").value) || 1));
    document.getElementById("modTotalQtyHint").textContent = `Total Qty: ${fmtQtyLots(lots * order.lotSize, order.lotSize)}`;
  }

  function openAveragePositionModal(posId) {
    const pos = state.positions.find((p) => p.id === posId);
    if (!pos) return;
    const inst = market.get(pos.symbol);
    if (!inst) return;
    averagePosId = posId;

    document.getElementById("averagePosTitle").textContent = `Average ${pos.symbol} (${pos.side})`;
    document.getElementById("averagePosSub").textContent = `Current: ${fmtQtyLots(pos.qty, pos.lotSize)} @ Avg ${fmtPrice(pos.avgEntry, inst.currency)}`;
    document.getElementById("avgAddLots").value = "1";
    document.getElementById("avgExecPrice").value = inst.ltp.toFixed(2);
    updateAveragePreview();
    document.getElementById("averagePosModalBackdrop").classList.add("open");
  }

  function updateAveragePreview() {
    const pos = state.positions.find((p) => p.id === averagePosId);
    if (!pos) return;
    const inst = market.get(pos.symbol);
    if (!inst) return;

    const addLots = Math.max(1, Math.floor(Number(document.getElementById("avgAddLots").value) || 1));
    const addQty = addLots * pos.lotSize;
    const execPrice = Number(document.getElementById("avgExecPrice").value) || inst.ltp;
    const projectedQty = pos.qty + addQty;
    const projectedAvg = ((pos.avgEntry * pos.qty) + (execPrice * addQty)) / projectedQty;
    const extraMargin = calculateMarginRequired(inst, addQty, execPrice, pos.product);
    const extraCharges = calculateOrderCharges(inst, pos.side, addQty, execPrice, pos.product);

    document.getElementById("avgAddQtyHint").textContent = `Adding: ${fmtQtyLots(addQty, pos.lotSize)}`;
    document.getElementById("averagePreview").innerHTML = `
      <div class="preview-row"><span>Current Position</span><span class="mono">${fmtQtyLots(pos.qty, pos.lotSize)} @ ${fmtPrice(pos.avgEntry, inst.currency)}</span></div>
      <div class="preview-row"><strong>Projected Total Qty</strong><strong class="mono">${fmtQtyLots(projectedQty, pos.lotSize)}</strong></div>
      <div class="preview-row"><strong>Projected Weighted Avg Entry</strong><strong class="mono text-pos">${fmtPrice(projectedAvg, inst.currency)}</strong></div>
      <div class="preview-divider"></div>
      <div class="preview-row"><span>Incremental Margin</span><span class="mono">${fmtInr(extraMargin)}</span></div>
      <div class="preview-row"><span>Est. Order Charges &amp; Taxes</span><span class="mono text-warn">${fmtInr(extraCharges.total)}</span></div>
    `;
  }

  function openFundsModal() {
    fundsMode = "ADD";
    syncFundsModalUi();
    document.getElementById("fundsModalBackdrop").classList.add("open");
  }

  function syncFundsModalUi() {
    document.getElementById("fundModeAdd").classList.toggle("active", fundsMode === "ADD");
    document.getElementById("fundModeReduce").classList.toggle("active", fundsMode === "REDUCE");
    document.getElementById("fundModeReset").classList.toggle("active", fundsMode === "RESET");

    const amt = Number(document.getElementById("fundAmountInput").value) || 0;
    const label = document.getElementById("fundAmountLabel");
    const submit = document.getElementById("submitFundsBtn");
    let projected = state.capital;

    if (fundsMode === "ADD") {
      label.textContent = "Amount to Add (₹)";
      submit.textContent = "Add Paper Funds";
      projected = state.capital + amt;
    } else if (fundsMode === "REDUCE") {
      label.textContent = "Amount to Reduce (₹)";
      submit.textContent = "Reduce Paper Funds";
      projected = Math.max(0, state.capital - amt);
    } else {
      label.textContent = "New Starting Capital (₹)";
      submit.textContent = "Reset Account & Balance";
      projected = amt;
    }

    document.getElementById("fundsPreview").innerHTML = `
      <div class="preview-row"><span>Current Capital</span><span class="mono">${fmtInr(state.capital)}</span></div>
      <div class="preview-row"><strong>Projected Capital After Action</strong><strong class="mono">${fmtInr(projected)}</strong></div>
      ${fundsMode === "RESET" ? `<div class="hint-text text-warn">Reset closes open paper positions/orders and logs a fresh starting entry in your Capital Ledger.</div>` : ""}
    `;
  }

  function openBrokerModal() {
    document.getElementById("brokerSelect").value = state.broker.provider || "PUBLIC_FREE";
    document.getElementById("brokerApiKey").value = state.broker.apiKey || "";
    document.getElementById("brokerAccessToken").value = state.broker.accessToken || "";
    renderBrokerStatusBox();
    renderAngelStatus();
    document.getElementById("brokerModalBackdrop").classList.add("open");
  }

  function renderBrokerStatusBox() {
    const liveCount = Array.from(market.values()).filter((x) => x.isLive).length;
    const isCustom = state.broker.provider && state.broker.provider !== "PUBLIC_FREE" && state.broker.accessToken;
    document.getElementById("brokerStatusBox").innerHTML = `
      <div class="preview-row"><span>Active Feed Mode</span><strong>${isCustom ? esc(state.broker.provider) + " + Public Live" : "Free Public Live Feeds (Binance + NSE/BSE/MCX)"}</strong></div>
      <div class="preview-row"><span>Live Instruments Active</span><strong class="mono text-pos">${liveCount} / ${market.size}</strong></div>
      <div class="hint-text">Clicking 1-Click Login opens the broker's official OAuth portal with your redirect callback automatically attached.</div>
    `;
  }

  let angelLoginError = null;

  function renderAngelStatus() {
    if (!Angel) return;
    const st = Angel.status();
    const apiEl = document.getElementById("angelApiKey");
    const ccEl = document.getElementById("angelClientCode");
    if (apiEl && !apiEl.value) apiEl.value = st.apiKey || state.broker.apiKey || "";
    if (ccEl && !ccEl.value) ccEl.value = st.clientCode || "";
    const el = document.getElementById("angelStatus");
    if (!el) return;
    el.classList.remove("ok", "error");
    if (st.connected) {
      el.textContent = `Connected${st.clientCode ? ` as ${st.clientCode}` : ""} until ${new Date(st.expiresAt).toLocaleTimeString("en-IN", { timeZone: "Asia/Kolkata", hour: "2-digit", minute: "2-digit" })} IST`;
      el.classList.add("ok");
    } else if (angelLoginError || st.lastError) {
      el.textContent = angelLoginError || st.lastError;
      el.classList.add("error");
    } else {
      el.textContent = "Not connected: Indian charts use the public relays.";
    }
    document.getElementById("angelLogoutBtn").hidden = !st.connected;
  }

  /** After logging in or out, Indian charts and quotes switch source, so refetch them. */
  function onAngelSessionChanged() {
    market.forEach((inst) => {
      if (!angelRef(inst)) return;
      Object.keys(TF_SECONDS).concat(["3M"]).forEach((tf) => liveHistoryFetched.delete(`${inst.symbol}_${tf}`));
    });
    updateFeedStatusPill();
    renderAngelStatus();
    pollAngelQuotes();
    loadRealCandlesForChart(currentChartSymbol, currentTf);
    scanZoneSignals();
  }

  async function connectAngel() {
    const btn = document.getElementById("angelConnectBtn");
    const el = document.getElementById("angelStatus");
    btn.disabled = true;
    el.classList.remove("ok", "error");
    el.textContent = "Logging in…";
    angelLoginError = null;
    try {
      await Angel.login({
        apiKey: document.getElementById("angelApiKey").value,
        clientCode: document.getElementById("angelClientCode").value,
        pin: document.getElementById("angelPin").value,
        totp: document.getElementById("angelTotp").value,
      });
      state.broker.provider = "ANGEL_ONE";
      state.broker.apiKey = document.getElementById("angelApiKey").value.trim();
      saveState();
      showToast("Angel One connected: NSE and BSE data now come from your SmartAPI session.", "success");
    } catch (e) {
      // Kept until the next attempt: onAngelSessionChanged() below re-renders the status line.
      angelLoginError = e && e.message ? e.message : String(e);
    } finally {
      document.getElementById("angelPin").value = "";
      document.getElementById("angelTotp").value = "";
      btn.disabled = false;
      onAngelSessionChanged();
    }
  }

  function launchBrokerOAuth(provider) {
    const apiKey = document.getElementById("brokerApiKey").value.trim();
    const redirectUri = encodeURIComponent(window.location.origin + window.location.pathname);
    let url = "";
    if (provider === "ANGEL_ONE") {
      url = `https://smartapi.angelbroking.com/publisher-login?api_key=${encodeURIComponent(apiKey || "YOUR_API_KEY")}`;
    } else if (provider === "KITE") {
      url = `https://kite.zerodha.com/connect/login?v=3&api_key=${encodeURIComponent(apiKey || "YOUR_API_KEY")}`;
    } else if (provider === "UPSTOX") {
      url = `https://api.upstox.com/v2/login/authorization/dialog?response_type=code&client_id=${encodeURIComponent(apiKey || "YOUR_CLIENT_ID")}&redirect_uri=${redirectUri}`;
    }
    if (url) {
      state.broker.provider = provider;
      state.broker.apiKey = apiKey;
      saveState();
      document.getElementById("brokerSelect").value = provider;
      window.open(url, "_blank", "noopener,noreferrer");
      showToast(`Opened ${provider} 1-Click Login in a new tab. Paste or return with your session token to complete.`, "info");
    }
  }

  function checkOAuthCallbackParams() {
    try {
      const params = new URLSearchParams(window.location.search);
      if (params.get("auth_token") && Angel && state.broker.apiKey &&
          Angel.fromPublisherRedirect(state.broker.apiKey, params)) {
        state.broker.provider = "ANGEL_ONE";
        state.broker.accessToken = "";
        state.broker.connectedAt = Date.now();
        saveState();
        window.history.replaceState({}, document.title, window.location.pathname);
        showToast("Angel One connected: NSE and BSE data now come from your SmartAPI session.", "success");
        return;
      }
      const token = params.get("auth_token") || params.get("request_token") || params.get("code") || params.get("access_token");
      if (token) {
        state.broker.accessToken = token;
        state.broker.connectedAt = Date.now();
        if (state.broker.provider === "PUBLIC_FREE") state.broker.provider = "ANGEL_ONE";
        saveState();
        showToast(`Broker OAuth token captured for ${state.broker.provider}!`, "success");
        window.history.replaceState({}, document.title, window.location.pathname);
      }
    } catch (_) {}
  }

  // =========================================================================
  // 11B. REAL-TIME OPTION CHAIN MODAL (NSE INDICES & F&O STOCKS)
  // =========================================================================
  function getOcConfig(key) {
    return OPTION_CHAIN_UNDERLYINGS.find((u) => u.key === key) || OPTION_CHAIN_UNDERLYINGS[0];
  }

  function resolveOptionChainUnderlying(symbol) {
    if (!symbol) return null;
    const raw = String(symbol).trim().toUpperCase();
    const direct = OPTION_CHAIN_UNDERLYINGS.find(
      (u) => u.key === raw || u.marketSym === raw || u.nseSym === raw
    );
    if (direct) return direct.key;

    const inst = market.get(raw);
    if (inst && inst.underlyingSym) {
      return resolveOptionChainUnderlying(inst.underlyingSym);
    }
    const base = raw.replace(/(-BSE|-FUT|-EQ|FUT|\d{2}[A-Z]{3}.*)$/i, "");
    const byBase = OPTION_CHAIN_UNDERLYINGS.find((u) => u.key === base || u.nseSym === base);
    return byBase ? byBase.key : null;
  }

  function fmtCompactInt(val) {
    const n = Number(val) || 0;
    const abs = Math.abs(n);
    if (abs >= 1e7) return `${(n / 1e7).toFixed(2)}Cr`;
    if (abs >= 1e5) return `${(n / 1e5).toFixed(2)}L`;
    if (abs >= 1e3) return `${(n / 1e3).toFixed(1)}K`;
    return String(Math.round(n));
  }

  function fmtSignedCompact(val) {
    const n = Number(val) || 0;
    if (n === 0) return "0";
    return (n > 0 ? "+" : "") + fmtCompactInt(n);
  }

  function formatExpiryLabel(dateObj) {
    const day = String(dateObj.getDate()).padStart(2, "0");
    const months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    return `${day}-${months[dateObj.getMonth()]}-${dateObj.getFullYear()}`;
  }

  function getUpcomingExpiries(cfg) {
    const { date: istNow } = getIstParts(new Date());
    const today = new Date(istNow.getFullYear(), istNow.getMonth(), istNow.getDate());
    const expiries = [];

    if (cfg.kind === "index") {
      // Weekly Thursdays for NSE Indices (next 4 expiries)
      const cursor = new Date(today.getTime());
      const daysToThu = (4 - cursor.getDay() + 7) % 7;
      cursor.setDate(cursor.getDate() + (daysToThu === 0 && istNow.getHours() >= 16 ? 7 : daysToThu));
      for (let i = 0; i < 4; i++) {
        expiries.push(formatExpiryLabel(new Date(cursor.getTime())));
        cursor.setDate(cursor.getDate() + 7);
      }
    } else {
      // Monthly last Thursday for NSE F&O Stocks (next 3 months)
      let y = today.getFullYear();
      let m = today.getMonth();
      while (expiries.length < 3) {
        const lastDay = new Date(y, m + 1, 0);
        const offset = (lastDay.getDay() - 4 + 7) % 7;
        lastDay.setDate(lastDay.getDate() - offset);
        if (lastDay >= today) {
          expiries.push(formatExpiryLabel(lastDay));
        }
        m += 1;
        if (m > 11) { m = 0; y += 1; }
      }
    }
    return expiries;
  }

  function daysUntilExpiry(expiryStr) {
    if (!expiryStr) return 5;
    const parsed = Date.parse(expiryStr.replace(/-/g, " "));
    if (!Number.isFinite(parsed)) return 5;
    const diffDays = (parsed - Date.now()) / 86400000;
    return Math.max(0.25, diffDays + 0.65);
  }

  // Standard Normal CDF approximation (Abramowitz & Stegun 7.1.26)
  function normalCdf(x) {
    const sign = x < 0 ? -1 : 1;
    const ax = Math.abs(x) / Math.SQRT2;
    const t = 1 / (1 + 0.3275911 * ax);
    const y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-ax * ax);
    return 0.5 * (1 + sign * y);
  }

  function normalPdf(x) {
    return Math.exp(-0.5 * x * x) / Math.sqrt(2 * Math.PI);
  }

  function blackScholesPrice(spot, strike, tYears, ivPct, isCall) {
    const S = Math.max(0.05, spot);
    const K = Math.max(0.05, strike);
    const r = 0.068; // India 91-day T-bill risk-free proxy
    const sigma = Math.max(0.06, ivPct / 100);
    const T = Math.max(1 / 365 / 24, tYears);
    const sqrtT = Math.sqrt(T);
    const d1 = (Math.log(S / K) + (r + 0.5 * sigma * sigma) * T) / (sigma * sqrtT);
    const d2 = d1 - sigma * sqrtT;
    if (isCall) {
      return Math.max(0.05, S * normalCdf(d1) - K * Math.exp(-r * T) * normalCdf(d2));
    }
    return Math.max(0.05, K * Math.exp(-r * T) * normalCdf(-d2) - S * normalCdf(-d1));
  }

  function blackScholesGreeks(spot, strike, tYears, ivPct, isCall) {
    const S = Math.max(0.05, spot);
    const K = Math.max(0.05, strike);
    const r = 0.068;
    const sigma = Math.max(0.06, (Number(ivPct) > 0 ? Number(ivPct) : 16) / 100);
    const T = Math.max(1 / (365 * 24), tYears);
    const sqrtT = Math.sqrt(T);
    const d1 = (Math.log(S / K) + (r + 0.5 * sigma * sigma) * T) / (sigma * sqrtT);
    const d2 = d1 - sigma * sqrtT;
    const nd1 = normalPdf(d1);
    const expRT = Math.exp(-r * T);

    const delta = isCall ? normalCdf(d1) : normalCdf(d1) - 1;
    const gamma = nd1 / (S * sigma * sqrtT);
    const thetaAnnual = isCall
      ? (-(S * nd1 * sigma) / (2 * sqrtT) - r * K * expRT * normalCdf(d2))
      : (-(S * nd1 * sigma) / (2 * sqrtT) + r * K * expRT * normalCdf(-d2));
    const theta = thetaAnnual / 365; // daily time decay
    const vega = (S * nd1 * sqrtT) / 100; // per 1% IV change

    return { delta, theta, gamma, vega };
  }

  function fmtGreekGamma(g) {
    const val = Number(g) || 0;
    if (val >= 0.001) return val.toFixed(4);
    return val.toFixed(5);
  }

  function hashSeed(str) {
    let h = 2166136261;
    for (let i = 0; i < str.length; i++) {
      h ^= str.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
    return (h >>> 0) / 4294967295;
  }

  function parseNseOptionChainPayload(json, cfg, requestedExpiry) {
    if (!json || !json.records || !Array.isArray(json.records.data) || json.records.data.length === 0) {
      return null;
    }
    const records = json.records;
    const expiries = Array.isArray(records.expiryDates) && records.expiryDates.length > 0
      ? records.expiryDates
      : getUpcomingExpiries(cfg);
    const activeExpiry = requestedExpiry && expiries.includes(requestedExpiry) ? requestedExpiry : expiries[0];
    const spotPrice = Number(records.underlyingValue) || (cfg.marketSym && market.get(cfg.marketSym)?.ltp) || cfg.fallbackSpot;
    if (!Number.isFinite(spotPrice) || spotPrice <= 0) return null;

    const tYears = daysUntilExpiry(activeExpiry) / 365;
    const byStrike = new Map();
    records.data.forEach((row) => {
      if (row.expiryDate !== activeExpiry) return;
      const strike = Number(row.strikePrice);
      if (!Number.isFinite(strike) || strike <= 0) return;
      const ce = row.CE || null;
      const pe = row.PE || null;
      const ceIv = ce ? (Number(ce.impliedVolatility) || 0) : 0;
      const peIv = pe ? (Number(pe.impliedVolatility) || 0) : 0;
      byStrike.set(strike, {
        strike,
        call: ce ? {
          ltp: Number(ce.lastPrice) || 0,
          oi: Number(ce.openInterest) || 0,
          chgOi: Number(ce.changeinOpenInterest) || 0,
          volume: Number(ce.totalTradedVolume) || 0,
          iv: ceIv,
          greeks: blackScholesGreeks(spotPrice, strike, tYears, ceIv > 0 ? ceIv : cfg.baseIv, true),
        } : null,
        put: pe ? {
          ltp: Number(pe.lastPrice) || 0,
          oi: Number(pe.openInterest) || 0,
          chgOi: Number(pe.changeinOpenInterest) || 0,
          volume: Number(pe.totalTradedVolume) || 0,
          iv: peIv,
          greeks: blackScholesGreeks(spotPrice, strike, tYears, peIv > 0 ? peIv : cfg.baseIv, false),
        } : null,
      });
    });

    const rows = Array.from(byStrike.values()).sort((a, b) => a.strike - b.strike);
    if (rows.length === 0) return null;

    let atmStrike = rows[0].strike;
    let minDiff = Math.abs(rows[0].strike - spotPrice);
    rows.forEach((r) => {
      const d = Math.abs(r.strike - spotPrice);
      if (d < minDiff) {
        minDiff = d;
        atmStrike = r.strike;
      }
    });

    return {
      underlyingKey: cfg.key,
      nseSym: cfg.nseSym,
      lotSize: cfg.lotSize,
      spotPrice,
      atmStrike,
      expiry: activeExpiry,
      expiries,
      rows,
      source: "NSE_LIVE",
      sourceLabel: "● NSE LIVE",
      isLive: true,
      updatedAt: Date.now(),
    };
  }

  function buildSpotAnchoredOptionChain(cfg, spotPrice, isLiveSpot, requestedExpiry) {
    const expiries = getUpcomingExpiries(cfg);
    const activeExpiry = requestedExpiry && expiries.includes(requestedExpiry) ? requestedExpiry : expiries[0];
    const step = cfg.strikeStep;
    const atmStrike = Math.round(spotPrice / step) * step;
    const dte = daysUntilExpiry(activeExpiry);
    const tYears = dte / 365;
    const rows = [];

    // Generate 25 strikes (±12 around ATM) so radius toggles (±5/±8/±12) work seamlessly
    for (let offset = -12; offset <= 12; offset++) {
      const strike = Math.max(step, atmStrike + offset * step);
      const moneyness = (strike - spotPrice) / Math.max(1, spotPrice);
      const skew = Math.abs(moneyness) * 28 + (moneyness < 0 ? 1.8 : 0.6);
      const callIv = Math.max(8, cfg.baseIv + skew + (hashSeed(`${cfg.key}_${strike}_CIV`) - 0.5) * 1.4);
      const putIv = Math.max(8, cfg.baseIv + skew + 0.9 + (hashSeed(`${cfg.key}_${strike}_PIV`) - 0.5) * 1.4);

      const callLtp = roundTick(blackScholesPrice(spotPrice, strike, tYears, callIv, true), 0.05);
      const putLtp = roundTick(blackScholesPrice(spotPrice, strike, tYears, putIv, false), 0.05);

      const distWeight = Math.exp(-Math.abs(offset) / 4.2);
      const scaleFactor = cfg.kind === "index" ? 180000 : 28000;
      const ceWallBoost = offset > 0 && offset <= 4 ? 1.45 : 0.85;
      const peWallBoost = offset < 0 && offset >= -4 ? 1.45 : 0.85;
      const roundBoost = strike % (step * 5) === 0 ? 1.35 : 1.0;

      const callOi = Math.round(scaleFactor * distWeight * ceWallBoost * roundBoost * (0.65 + hashSeed(`${cfg.key}_${activeExpiry}_${strike}_COI`) * 0.9));
      const putOi = Math.round(scaleFactor * distWeight * peWallBoost * roundBoost * (0.65 + hashSeed(`${cfg.key}_${activeExpiry}_${strike}_POI`) * 0.9));
      const callChgOi = Math.round(callOi * ((hashSeed(`${cfg.key}_${strike}_CCHG`) - 0.36) * 0.24));
      const putChgOi = Math.round(putOi * ((hashSeed(`${cfg.key}_${strike}_PCHG`) - 0.36) * 0.24));
      const callVol = Math.round(callOi * (1.2 + hashSeed(`${cfg.key}_${strike}_CVOL`) * 2.8));
      const putVol = Math.round(putOi * (1.2 + hashSeed(`${cfg.key}_${strike}_PVOL`) * 2.8));

      const callGreeks = blackScholesGreeks(spotPrice, strike, tYears, callIv, true);
      const putGreeks = blackScholesGreeks(spotPrice, strike, tYears, putIv, false);

      rows.push({
        strike,
        call: { ltp: callLtp, oi: callOi, chgOi: callChgOi, volume: callVol, iv: Number(callIv.toFixed(1)), greeks: callGreeks },
        put: { ltp: putLtp, oi: putOi, chgOi: putChgOi, volume: putVol, iv: Number(putIv.toFixed(1)), greeks: putGreeks },
      });
    }

    return {
      underlyingKey: cfg.key,
      nseSym: cfg.nseSym,
      lotSize: cfg.lotSize,
      spotPrice,
      atmStrike,
      expiry: activeExpiry,
      expiries,
      rows,
      source: isLiveSpot ? "LIVE_SPOT_ANCHORED" : "SIM_MODEL",
      sourceLabel: isLiveSpot ? "● LIVE SPOT" : "SIM MODEL",
      isLive: Boolean(isLiveSpot),
      updatedAt: Date.now(),
    };
  }

  async function resolveLiveSpotForUnderlying(cfg) {
    if (cfg.marketSym && market.has(cfg.marketSym)) {
      const inst = market.get(cfg.marketSym);
      if (inst && Number.isFinite(inst.ltp) && inst.ltp > 0) {
        return { price: inst.ltp, isLive: Boolean(inst.isLive) };
      }
    }
    const cached = ocState.spotCache.get(cfg.key);
    if (cached && Date.now() - cached.ts < 15000) {
      return { price: cached.price, isLive: cached.isLive };
    }
    if (cfg.yahooSym) {
      const q = await fetchYahooQuote(cfg.yahooSym);
      if (q && Number.isFinite(q.price) && q.price > 0) {
        ocState.spotCache.set(cfg.key, { price: q.price, isLive: true, ts: Date.now() });
        return { price: q.price, isLive: true };
      }
    }
    return { price: cfg.fallbackSpot, isLive: false };
  }

  async function fetchOptionChainData(underlyingKey, requestedExpiry = null) {
    const cfg = getOcConfig(underlyingKey);
    const reqId = ++ocState.requestSeq;
    ocState.underlyingKey = cfg.key;
    ocState.selectedExpiry = requestedExpiry;
    ocState.isLoading = true;
    renderOptionChainLoadingState(cfg);

    // 1. Attempt live NSE Option Chain API via CORS relay
    const nseUrl = cfg.kind === "index"
      ? `https://www.nseindia.com/api/option-chain-indices?symbol=${encodeURIComponent(cfg.nseSym)}`
      : `https://www.nseindia.com/api/option-chain-equities?symbol=${encodeURIComponent(cfg.nseSym)}`;

    let snapshot = null;
    try {
      const json = await fetchJsonWithCorsRelay(nseUrl, 5000);
      snapshot = parseNseOptionChainPayload(json, cfg, requestedExpiry);
    } catch (_) {
      snapshot = null;
    }

    // 2. Fallback to real-time live spot-anchored Black-Scholes option chain
    if (!snapshot) {
      const spotInfo = await resolveLiveSpotForUnderlying(cfg);
      snapshot = buildSpotAnchoredOptionChain(cfg, spotInfo.price, spotInfo.isLive, requestedExpiry);
    }

    if (reqId !== ocState.requestSeq) return; // stale response guard
    ocState.isLoading = false;
    ocState.selectedExpiry = snapshot.expiry;
    ocState.snapshot = snapshot;
    renderOptionChainModal();
  }

  function renderOptionChainLoadingState(cfg) {
    const tag = document.getElementById("ocSourceTag");
    if (tag) {
      tag.textContent = "SYNCING…";
      tag.className = "feed-tag sim";
    }
    const lotChip = document.getElementById("ocLotChip");
    if (lotChip) lotChip.textContent = `LOT ${cfg.lotSize}`;
    const title = document.getElementById("optionChainModalTitle");
    if (title) title.textContent = `${cfg.label} Option Chain`;
    if (!ocState.snapshot || ocState.snapshot.underlyingKey !== cfg.key) {
      const tbody = document.getElementById("optionChainBody");
      if (tbody) {
        tbody.innerHTML = `<tr><td colspan="11" class="empty-state">Fetching real-time near-the-money strikes for ${esc(cfg.label)}…</td></tr>`;
      }
    }
  }

  function renderOptionChainModal() {
    const snap = ocState.snapshot;
    if (!snap) return;
    const cfg = getOcConfig(snap.underlyingKey);

    // Header metadata
    const titleEl = document.getElementById("optionChainModalTitle");
    const subEl = document.getElementById("ocModalSub");
    const tagEl = document.getElementById("ocSourceTag");
    const lotEl = document.getElementById("ocLotChip");
    const underlyingSel = document.getElementById("ocUnderlyingSelect");
    const expirySel = document.getElementById("ocExpirySelect");

    if (titleEl) titleEl.textContent = `${cfg.label} Option Chain`;
    if (lotEl) lotEl.textContent = `LOT ${snap.lotSize}`;
    if (tagEl) {
      tagEl.textContent = snap.sourceLabel;
      tagEl.className = `feed-tag ${snap.isLive ? "live" : "sim"}`;
    }
    if (subEl) {
      subEl.textContent = `Spot: ${fmtPrice(snap.spotPrice, "₹")} • ATM: ${snap.atmStrike.toLocaleString("en-IN")} • Expiry: ${snap.expiry}`;
    }
    if (underlyingSel && underlyingSel.value !== snap.underlyingKey) {
      underlyingSel.value = snap.underlyingKey;
    }
    if (expirySel) {
      const existingOpts = Array.from(expirySel.options).map((o) => o.value).join("|");
      const nextOpts = snap.expiries.join("|");
      if (existingOpts !== nextOpts) {
        expirySel.innerHTML = snap.expiries
          .map((exp) => `<option value="${esc(exp)}"${exp === snap.expiry ? " selected" : ""}>${esc(exp)}</option>`)
          .join("");
      } else {
        expirySel.value = snap.expiry;
      }
    }

    // Slice near-the-money rows centered on ATM
    const allRows = snap.rows;
    let atmIdx = 0;
    let bestDist = Infinity;
    allRows.forEach((r, idx) => {
      const d = Math.abs(r.strike - snap.atmStrike);
      if (d < bestDist) { bestDist = d; atmIdx = idx; }
    });
    const radius = Math.max(3, Number(ocState.strikeRadius) || 5);
    const startIdx = Math.max(0, atmIdx - radius);
    const endIdx = Math.min(allRows.length, atmIdx + radius + 1);
    const ntmRows = allRows.slice(startIdx, endIdx);

    // Aggregate OI, PCR, Call Wall (Resistance), Put Wall (Support)
    let totalCallOi = 0;
    let totalPutOi = 0;
    let maxRowOi = 1;
    let maxCallOi = -1;
    let maxCallStrike = null;
    let maxPutOi = -1;
    let maxPutStrike = null;

    ntmRows.forEach((r) => {
      const cOi = r.call ? r.call.oi : 0;
      const pOi = r.put ? r.put.oi : 0;
      totalCallOi += cOi;
      totalPutOi += pOi;
      if (cOi > maxRowOi) maxRowOi = cOi;
      if (pOi > maxRowOi) maxRowOi = pOi;
      if (cOi > maxCallOi) { maxCallOi = cOi; maxCallStrike = r.strike; }
      if (pOi > maxPutOi) { maxPutOi = pOi; maxPutStrike = r.strike; }
    });

    const pcr = totalCallOi > 0 ? totalPutOi / totalCallOi : 1;
    const biasText = pcr >= 1.15 ? "Bullish (Put Support)" : pcr <= 0.85 ? "Bearish (Call Resistance)" : "Neutral / Rangebound";
    const biasCls = pcr >= 1.15 ? "text-pos" : pcr <= 0.85 ? "text-neg" : "text-warn";

    document.getElementById("ocSpotVal").textContent = fmtPrice(snap.spotPrice, "₹");
    document.getElementById("ocAtmVal").textContent = snap.atmStrike.toLocaleString("en-IN");
    const pcrEl = document.getElementById("ocPcrVal");
    pcrEl.textContent = pcr.toFixed(2);
    pcrEl.className = `oc-stat-val mono ${biasCls}`;
    document.getElementById("ocCallWallVal").textContent = maxCallStrike != null
      ? `${maxCallStrike.toLocaleString("en-IN")} (${fmtCompactInt(maxCallOi)})`
      : "--";
    document.getElementById("ocPutWallVal").textContent = maxPutStrike != null
      ? `${maxPutStrike.toLocaleString("en-IN")} (${fmtCompactInt(maxPutOi)})`
      : "--";
    const biasEl = document.getElementById("ocBiasVal");
    biasEl.textContent = biasText;
    biasEl.className = `oc-stat-val ${biasCls}`;
    document.getElementById("ocUpdatedHint").textContent = `Updated: ${fmtIstTime(snap.updatedAt)} IST`;

    // Render Top 5 Call OI vs Top 5 Put OI D3.js horizontal multi-bar chart
    renderOptionChainOiChart(snap);

    // Sync table header with active column mode (Volume/OI vs Greeks)
    const isGreeks = ocState.viewMode === "greeks";
    renderOptionChainTableHeader(isGreeks);

    const hintEl = document.getElementById("ocHintText");
    if (hintEl) {
      hintEl.textContent = isGreeks
        ? "Black-Scholes Greeks: Δ (Delta), Θ (Daily Decay), Γ (Gamma), ν (Vega per 1% IV). Click CE/PE LTP to trade."
        : "Click any Call (CE) or Put (PE) LTP to open the paper order ticket for that strike.";
    }

    // Render Call / Strike / Put table rows
    const tbody = document.getElementById("optionChainBody");
    if (ntmRows.length === 0) {
      tbody.innerHTML = `<tr><td colspan="11" class="empty-state">No near-the-money strikes available for this expiry.</td></tr>`;
      return;
    }

    const tYearsFallback = daysUntilExpiry(snap.expiry) / 365;

    tbody.innerHTML = ntmRows.map((r) => {
      const isAtm = r.strike === snap.atmStrike;
      const callItm = r.strike < snap.spotPrice;
      const putItm = r.strike > snap.spotPrice;
      const c = r.call;
      const p = r.put;

      if (isGreeks) {
        const cg = c ? (c.greeks || blackScholesGreeks(snap.spotPrice, r.strike, tYearsFallback, c.iv || cfg.baseIv, true)) : null;
        const pg = p ? (p.greeks || blackScholesGreeks(snap.spotPrice, r.strike, tYearsFallback, p.iv || cfg.baseIv, false)) : null;

        return `
          <tr class="${isAtm ? "oc-atm-row" : ""}">
            <td class="num mono hide-sm oc-greek-vega ${callItm ? "oc-itm-call" : ""}">${cg ? cg.vega.toFixed(2) : "--"}</td>
            <td class="num mono hide-sm oc-greek-gamma ${callItm ? "oc-itm-call" : ""}">${cg ? fmtGreekGamma(cg.gamma) : "--"}</td>
            <td class="num mono oc-greek-theta ${callItm ? "oc-itm-call" : ""}">${cg ? cg.theta.toFixed(2) : "--"}</td>
            <td class="num mono oc-greek-delta-call ${callItm ? "oc-itm-call" : ""}">${cg ? cg.delta.toFixed(2) : "--"}</td>
            <td class="num ${callItm ? "oc-itm-call" : ""}">
              ${c ? `<button class="oc-ltp-btn call" data-action="oc-trade-leg" data-strike="${r.strike}" data-opt-type="CE" title="Paper trade ${esc(snap.nseSym)} ${r.strike} CE">${c.ltp.toFixed(2)}</button>` : "--"}
            </td>
            <td class="mono oc-strike-cell">
              ${r.strike.toLocaleString("en-IN")}${isAtm ? `<span class="oc-atm-badge">ATM</span>` : ""}
            </td>
            <td class="num ${putItm ? "oc-itm-put" : ""}">
              ${p ? `<button class="oc-ltp-btn put" data-action="oc-trade-leg" data-strike="${r.strike}" data-opt-type="PE" title="Paper trade ${esc(snap.nseSym)} ${r.strike} PE">${p.ltp.toFixed(2)}</button>` : "--"}
            </td>
            <td class="num mono oc-greek-delta-put ${putItm ? "oc-itm-put" : ""}">${pg ? pg.delta.toFixed(2) : "--"}</td>
            <td class="num mono oc-greek-theta ${putItm ? "oc-itm-put" : ""}">${pg ? pg.theta.toFixed(2) : "--"}</td>
            <td class="num mono hide-sm oc-greek-gamma ${putItm ? "oc-itm-put" : ""}">${pg ? fmtGreekGamma(pg.gamma) : "--"}</td>
            <td class="num mono hide-sm oc-greek-vega ${putItm ? "oc-itm-put" : ""}">${pg ? pg.vega.toFixed(2) : "--"}</td>
          </tr>
        `;
      }

      const callOiPct = c ? Math.min(100, Math.round((c.oi / maxRowOi) * 100)) : 0;
      const putOiPct = p ? Math.min(100, Math.round((p.oi / maxRowOi) * 100)) : 0;
      const cChgCls = c && c.chgOi > 0 ? "text-pos" : c && c.chgOi < 0 ? "text-neg" : "text-muted";
      const pChgCls = p && p.chgOi > 0 ? "text-pos" : p && p.chgOi < 0 ? "text-neg" : "text-muted";

      return `
        <tr class="${isAtm ? "oc-atm-row" : ""}">
          <td class="num mono oc-oi-cell ${callItm ? "oc-itm-call" : ""}">
            <span class="oc-oi-bar call" style="width:${callOiPct}%"></span>
            <span class="oc-oi-val">${c ? fmtCompactInt(c.oi) : "--"}</span>
          </td>
          <td class="num mono hide-sm ${cChgCls} ${callItm ? "oc-itm-call" : ""}">${c ? fmtSignedCompact(c.chgOi) : "--"}</td>
          <td class="num mono ${callItm ? "oc-itm-call" : ""}">${c ? fmtCompactInt(c.volume) : "--"}</td>
          <td class="num mono hide-sm text-muted ${callItm ? "oc-itm-call" : ""}">${c && c.iv > 0 ? c.iv.toFixed(1) : "--"}</td>
          <td class="num ${callItm ? "oc-itm-call" : ""}">
            ${c ? `<button class="oc-ltp-btn call" data-action="oc-trade-leg" data-strike="${r.strike}" data-opt-type="CE" title="Paper trade ${esc(snap.nseSym)} ${r.strike} CE">${c.ltp.toFixed(2)}</button>` : "--"}
          </td>
          <td class="mono oc-strike-cell">
            ${r.strike.toLocaleString("en-IN")}${isAtm ? `<span class="oc-atm-badge">ATM</span>` : ""}
          </td>
          <td class="num ${putItm ? "oc-itm-put" : ""}">
            ${p ? `<button class="oc-ltp-btn put" data-action="oc-trade-leg" data-strike="${r.strike}" data-opt-type="PE" title="Paper trade ${esc(snap.nseSym)} ${r.strike} PE">${p.ltp.toFixed(2)}</button>` : "--"}
          </td>
          <td class="num mono hide-sm text-muted ${putItm ? "oc-itm-put" : ""}">${p && p.iv > 0 ? p.iv.toFixed(1) : "--"}</td>
          <td class="num mono ${putItm ? "oc-itm-put" : ""}">${p ? fmtCompactInt(p.volume) : "--"}</td>
          <td class="num mono hide-sm ${pChgCls} ${putItm ? "oc-itm-put" : ""}">${p ? fmtSignedCompact(p.chgOi) : "--"}</td>
          <td class="num mono oc-oi-cell ${putItm ? "oc-itm-put" : ""}">
            <span class="oc-oi-bar put" style="width:${putOiPct}%"></span>
            <span class="oc-oi-val">${p ? fmtCompactInt(p.oi) : "--"}</span>
          </td>
        </tr>
      `;
    }).join("");
  }

  function renderOptionChainTableHeader(isGreeks) {
    const thead = document.getElementById("optionChainHead");
    if (!thead) return;
    if (isGreeks) {
      thead.innerHTML = `
        <tr class="oc-group-row">
          <th colspan="5" class="oc-group-call">CALLS (CE) — GREEKS</th>
          <th class="oc-group-strike">STRIKE</th>
          <th colspan="5" class="oc-group-put">PUTS (PE) — GREEKS</th>
        </tr>
        <tr>
          <th class="num hide-sm">Vega (&nu;)</th>
          <th class="num hide-sm">Gamma (&Gamma;)</th>
          <th class="num">Theta (&Theta;)</th>
          <th class="num">Delta (&Delta;)</th>
          <th class="num">CE LTP</th>
          <th class="oc-strike-head">Strike Price</th>
          <th class="num">PE LTP</th>
          <th class="num">Delta (&Delta;)</th>
          <th class="num">Theta (&Theta;)</th>
          <th class="num hide-sm">Gamma (&Gamma;)</th>
          <th class="num hide-sm">Vega (&nu;)</th>
        </tr>
      `;
    } else {
      thead.innerHTML = `
        <tr class="oc-group-row">
          <th colspan="5" class="oc-group-call">CALLS (CE)</th>
          <th class="oc-group-strike">STRIKE</th>
          <th colspan="5" class="oc-group-put">PUTS (PE)</th>
        </tr>
        <tr>
          <th class="num">OI</th>
          <th class="num hide-sm">Chg OI</th>
          <th class="num">Volume</th>
          <th class="num hide-sm">IV %</th>
          <th class="num">CE LTP</th>
          <th class="oc-strike-head">Strike Price</th>
          <th class="num">PE LTP</th>
          <th class="num hide-sm">IV %</th>
          <th class="num">Volume</th>
          <th class="num hide-sm">Chg OI</th>
          <th class="num">OI</th>
        </tr>
      `;
    }
  }

  // D3.js Horizontal Multi-Bar Chart comparing Top 5 Call OI vs Top 5 Put OI strikes
  function renderOptionChainOiChart(snap) {
    const container = document.getElementById("ocOiChartContainer");
    if (!container) return;

    const rows = (snap && Array.isArray(snap.rows)) ? snap.rows : [];
    if (rows.length === 0) {
      container.innerHTML = `<div class="empty-state" style="padding:18px;">No Open Interest data available to chart.</div>`;
      return;
    }

    // Select Top 5 Call OI strikes (Resistance) and Top 5 Put OI strikes (Support)
    const top5Call = [...rows]
      .filter((r) => (r.call?.oi || 0) > 0)
      .sort((a, b) => (b.call?.oi || 0) - (a.call?.oi || 0))
      .slice(0, 5);
    const top5Put = [...rows]
      .filter((r) => (r.put?.oi || 0) > 0)
      .sort((a, b) => (b.put?.oi || 0) - (a.put?.oi || 0))
      .slice(0, 5);

    const topCallSet = new Set(top5Call.map((r) => r.strike));
    const topPutSet = new Set(top5Put.map((r) => r.strike));
    const strikeUnion = new Map();
    top5Call.forEach((r) => strikeUnion.set(r.strike, r));
    top5Put.forEach((r) => strikeUnion.set(r.strike, r));

    // Sort descending by strike price so upper resistance strikes sit at top & lower support at bottom
    const chartData = Array.from(strikeUnion.values())
      .sort((a, b) => b.strike - a.strike)
      .map((r) => ({
        strike: r.strike,
        strikeLabel: `${r.strike.toLocaleString("en-IN")}${r.strike === snap.atmStrike ? " ★" : ""}`,
        isAtm: r.strike === snap.atmStrike,
        isTopCall: topCallSet.has(r.strike),
        isTopPut: topPutSet.has(r.strike),
        callOi: r.call?.oi || 0,
        putOi: r.put?.oi || 0,
        callChgOi: r.call?.chgOi || 0,
        putChgOi: r.put?.chgOi || 0,
      }));

    const subEl = document.getElementById("ocOiChartSub");
    if (subEl) {
      const topRes = top5Call[0];
      const topSup = top5Put[0];
      subEl.textContent =
        `Top 5 Call vs Top 5 Put OI (${chartData.length} key strikes)` +
        (topRes ? ` • Peak Res: ${topRes.strike.toLocaleString("en-IN")} (${fmtCompactInt(topRes.call.oi)})` : "") +
        (topSup ? ` • Peak Sup: ${topSup.strike.toLocaleString("en-IN")} (${fmtCompactInt(topSup.put.oi)})` : "");
    }

    if (typeof window.d3 === "undefined") {
      container.innerHTML = `<div class="empty-state" style="padding:18px;">D3.js is loading or unavailable offline.</div>`;
      return;
    }

    const d3 = window.d3;
    const rootStyle = getComputedStyle(document.documentElement);
    const callColor = rootStyle.getPropertyValue("--sell").trim() || "#dc2626";
    const putColor = rootStyle.getPropertyValue("--buy").trim() || "#16a34a";
    const primaryColor = rootStyle.getPropertyValue("--info-text").trim() || "#60a5fa";

    const containerWidth = Math.max(320, Math.floor(container.clientWidth || 720));
    const rowHeight = 30;
    const margin = { top: 8, right: 64, bottom: 26, left: 78 };
    const innerWidth = Math.max(160, containerWidth - margin.left - margin.right);
    const innerHeight = Math.max(145, chartData.length * rowHeight);
    const totalHeight = innerHeight + margin.top + margin.bottom;

    container.innerHTML = "";

    const tooltip = d3.select(container)
      .append("div")
      .attr("class", "oc-d3-tooltip");

    const svg = d3.select(container)
      .append("svg")
      .attr("viewBox", `0 0 ${containerWidth} ${totalHeight}`)
      .attr("height", totalHeight)
      .attr("preserveAspectRatio", "xMidYMid meet");

    const g = svg.append("g")
      .attr("transform", `translate(${margin.left},${margin.top})`);

    const maxOi = Math.max(
      1,
      d3.max(chartData, (d) => Math.max(d.callOi, d.putOi)) || 1
    );

    const x = d3.scaleLinear()
      .domain([0, maxOi * 1.12])
      .nice()
      .range([0, innerWidth]);

    const y0 = d3.scaleBand()
      .domain(chartData.map((d) => d.strikeLabel))
      .range([0, innerHeight])
      .paddingInner(0.24)
      .paddingOuter(0.12);

    const y1 = d3.scaleBand()
      .domain(["CALL", "PUT"])
      .range([0, y0.bandwidth()])
      .padding(0.12);

    // Vertical gridlines
    g.append("g")
      .attr("class", "oc-d3-grid")
      .call(
        d3.axisBottom(x)
          .ticks(5)
          .tickSize(innerHeight)
          .tickFormat("")
      );

    // X Axis (Open Interest)
    g.append("g")
      .attr("class", "oc-d3-axis")
      .attr("transform", `translate(0,${innerHeight})`)
      .call(
        d3.axisBottom(x)
          .ticks(5)
          .tickFormat((v) => fmtCompactInt(v))
      );

    // Y Axis (Strike Prices)
    const yAxis = g.append("g")
      .attr("class", "oc-d3-axis")
      .call(d3.axisLeft(y0).tickSizeOuter(0));

    yAxis.selectAll("text")
      .style("font-weight", (label) => (String(label).includes("★") ? "800" : "600"))
      .style("fill", (label) => (String(label).includes("★") ? primaryColor : null));

    const showTip = (event, d) => {
      const role = d.callOi >= d.putOi ? "Resistance Zone (Call Heavy)" : "Support Zone (Put Heavy)";
      const [mx, my] = d3.pointer(event, container);
      tooltip
        .html(
          `<strong>Strike ${d.strike.toLocaleString("en-IN")}${d.isAtm ? " (ATM)" : ""}</strong><br/>` +
          `<span class="text-neg">Call OI:</span> <span class="mono">${fmtCompactInt(d.callOi)}</span> (${fmtSignedCompact(d.callChgOi)})<br/>` +
          `<span class="text-pos">Put OI:</span> <span class="mono">${fmtCompactInt(d.putOi)}</span> (${fmtSignedCompact(d.putChgOi)})<br/>` +
          `<span class="text-muted">${role}</span>`
        )
        .style("opacity", "1")
        .style("left", `${Math.min(containerWidth - 210, Math.max(8, mx + 12))}px`)
        .style("top", `${Math.max(4, my - 22)}px`);
    };

    const hideTip = () => {
      tooltip.style("opacity", "0");
    };

    // Grouped multi-bar rows
    const strikeGroups = g.selectAll("g.oc-strike-group")
      .data(chartData)
      .join("g")
      .attr("class", "oc-strike-group")
      .attr("transform", (d) => `translate(0,${y0(d.strikeLabel)})`)
      .on("mousemove", showTip)
      .on("mouseleave", hideTip);

    // Highlight ATM row softly behind bars
    strikeGroups
      .filter((d) => d.isAtm)
      .append("rect")
      .attr("x", 0)
      .attr("y", -2)
      .attr("width", innerWidth)
      .attr("height", y0.bandwidth() + 4)
      .attr("rx", 4)
      .attr("fill", primaryColor)
      .attr("fill-opacity", 0.08);

    // Call OI bar (Top bar in pair — Resistance)
    strikeGroups.append("rect")
      .attr("y", y1("CALL"))
      .attr("x", 0)
      .attr("height", Math.max(4, y1.bandwidth()))
      .attr("rx", 3)
      .attr("fill", callColor)
      .attr("fill-opacity", (d) => (d.isTopCall ? 0.9 : 0.42))
      .attr("width", 0)
      .transition()
      .duration(260)
      .attr("width", (d) => Math.max(d.callOi > 0 ? 2 : 0, x(d.callOi)));

    // Put OI bar (Bottom bar in pair — Support)
    strikeGroups.append("rect")
      .attr("y", y1("PUT"))
      .attr("x", 0)
      .attr("height", Math.max(4, y1.bandwidth()))
      .attr("rx", 3)
      .attr("fill", putColor)
      .attr("fill-opacity", (d) => (d.isTopPut ? 0.9 : 0.42))
      .attr("width", 0)
      .transition()
      .duration(260)
      .attr("width", (d) => Math.max(d.putOi > 0 ? 2 : 0, x(d.putOi)));

    // Value labels at end of Call OI & Put OI bars
    strikeGroups.append("text")
      .attr("class", "oc-d3-bar-label")
      .attr("x", (d) => x(d.callOi) + 5)
      .attr("y", y1("CALL") + y1.bandwidth() / 2 + 3.5)
      .text((d) => (d.callOi > 0 ? fmtCompactInt(d.callOi) : ""));

    strikeGroups.append("text")
      .attr("class", "oc-d3-bar-label")
      .attr("x", (d) => x(d.putOi) + 5)
      .attr("y", y1("PUT") + y1.bandwidth() / 2 + 3.5)
      .text((d) => (d.putOi > 0 ? fmtCompactInt(d.putOi) : ""));
  }

  function openOptionChainModal(symbolOrKey = null) {
    const resolved = resolveOptionChainUnderlying(symbolOrKey) || ocState.underlyingKey || "NIFTY";
    ocState.isOpen = true;
    ocState.underlyingKey = resolved;

    const backdrop = document.getElementById("optionChainModalBackdrop");
    if (backdrop) {
      backdrop.classList.add("open");
      backdrop.setAttribute("aria-hidden", "false");
    }
    const sel = document.getElementById("ocUnderlyingSelect");
    if (sel) sel.value = resolved;

    fetchOptionChainData(resolved, null);

    if (ocState.refreshTimer) clearInterval(ocState.refreshTimer);
    ocState.refreshTimer = setInterval(() => {
      if (ocState.isOpen && !ocState.isLoading) {
        fetchOptionChainData(ocState.underlyingKey, ocState.selectedExpiry);
      }
    }, 12000);
  }

  function closeOptionChainModal() {
    ocState.isOpen = false;
    if (ocState.refreshTimer) {
      clearInterval(ocState.refreshTimer);
      ocState.refreshTimer = null;
    }
    const backdrop = document.getElementById("optionChainModalBackdrop");
    if (backdrop) {
      backdrop.classList.remove("open");
      backdrop.setAttribute("aria-hidden", "true");
    }
  }

  function openOptionContractTicket(strike, optionType) {
    const snap = ocState.snapshot;
    if (!snap) return;
    const row = snap.rows.find((r) => r.strike === Number(strike));
    const leg = row && (optionType === "CE" ? row.call : row.put);
    if (!leg) return;

    const cfg = getOcConfig(snap.underlyingKey);
    const expShort = String(snap.expiry || "").split("-").slice(0, 2).join("").toUpperCase();
    const contractSym = `${cfg.nseSym}${expShort}${Math.round(strike)}${optionType}`;

    if (!market.has(contractSym)) {
      const ltp = Math.max(0.05, Number(leg.ltp) || 1);
      market.set(contractSym, {
        symbol: contractSym,
        name: `${cfg.nseSym} ${snap.expiry} ${strike} ${optionType}`,
        segment: "NSE",
        type: "OPTIONS",
        category: "FNO",
        currency: "₹",
        lotSize: cfg.lotSize,
        tickSize: 0.05,
        ltp,
        prevClose: ltp,
        high: ltp * 1.04,
        low: Math.max(0.05, ltp * 0.96),
        open: ltp,
        underlyingSym: cfg.marketSym || cfg.key,
        optionType,
        strike: Number(strike),
        volPct: 0.004,
        isLive: snap.isLive,
        source: snap.sourceLabel,
        lastUpdated: Date.now(),
      });
    } else {
      applyPriceUpdate(contractSym, leg.ltp, { isLive: snap.isLive, source: snap.sourceLabel });
    }

    closeOptionChainModal();
    openOrderModal(contractSym, "BUY");
  }

  function syncChartOptionChainButton() {
    const btn = document.getElementById("chartOptionChainBtn");
    if (!btn) return;
    const ocKey = resolveOptionChainUnderlying(currentChartSymbol);
    btn.style.display = ocKey ? "inline-flex" : "none";
  }

  function syncOpenOptionChainWithLiveSpot() {
    if (!ocState.isOpen || !ocState.snapshot) return;
    if (ocState.snapshot.source === "NSE_LIVE") return;
    const cfg = getOcConfig(ocState.snapshot.underlyingKey);
    const inst = cfg.marketSym ? market.get(cfg.marketSym) : null;
    if (!inst || !Number.isFinite(inst.ltp) || inst.ltp <= 0) return;
    if (Math.abs(inst.ltp - ocState.snapshot.spotPrice) < 0.05) return;
    ocState.snapshot = buildSpotAnchoredOptionChain(cfg, inst.ltp, Boolean(inst.isLive), ocState.selectedExpiry);
    renderOptionChainModal();
  }

  // =========================================================================
  // 12. EVENT LISTENERS & CHART INTERACTION
  // =========================================================================
  function bindEvents() {
    // Populate chart selector
    const chartSel = document.getElementById("chartSymbolSelect");
    chartSel.innerHTML = Array.from(market.values())
      .map((i) => `<option value="${esc(i.symbol)}">${esc(i.symbol)} (${esc(i.segment)} • Lot ${i.lotSize})</option>`)
      .join("");
    chartSel.value = currentChartSymbol;
    syncChartOptionChainButton();

    chartSel.addEventListener("change", (e) => {
      currentChartSymbol = e.target.value;
      chartPanOffset = 0;
      measurePointA = null;
      measurePointB = null;
      syncChartOptionChainButton();
      loadRealCandlesForChart(currentChartSymbol, currentTf);
      drawChart();
      renderChartPerformanceTab();
    });

    // Chart panel sub-tabs (Live Chart & OI vs Performance)
    document.querySelectorAll("#chartSubTabs .subtab-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        switchChartSubTab(btn.dataset.csub);
      });
    });

    // Populate Option Chain underlying selector (NSE Indices + F&O Stocks)
    const ocSel = document.getElementById("ocUnderlyingSelect");
    if (ocSel) {
      const indices = OPTION_CHAIN_UNDERLYINGS.filter((u) => u.kind === "index");
      const equities = OPTION_CHAIN_UNDERLYINGS.filter((u) => u.kind === "equity");
      ocSel.innerHTML = `
        <optgroup label="NSE Indices">
          ${indices.map((u) => `<option value="${esc(u.key)}">${esc(u.label)}</option>`).join("")}
        </optgroup>
        <optgroup label="NSE F&amp;O Stocks">
          ${equities.map((u) => `<option value="${esc(u.key)}">${esc(u.label)}</option>`).join("")}
        </optgroup>
      `;
      ocSel.value = ocState.underlyingKey;
    }

    // Main Tabs
    document.querySelectorAll(".nav-tab").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentTab = btn.dataset.tab;
        document.querySelectorAll(".nav-tab").forEach((b) => b.classList.toggle("active", b === btn));
        document.querySelectorAll(".tab-panel").forEach((p) => p.classList.toggle("active", p.id === `panel-${currentTab}`));
        if (currentTab === "chart") {
          loadRealCandlesForChart(currentChartSymbol, currentTf);
          setTimeout(drawChart, 30);
        }
        if (currentTab === "strategy") renderStrategy();
        if (currentTab === "settings") renderSettings();
      });
    });

    bindStrategyWorkbench();
    bindSettings();
    bindTableControls();

    // Topbar buttons
    document.getElementById("refreshLiveBtn").addEventListener("click", () => {
      pollBinanceRest();
      pollPublicIndiaAndMcxQuotes(true);
    });
    document.getElementById("openOptionChainModalBtn").addEventListener("click", () => {
      const activeKey = resolveOptionChainUnderlying(currentChartSymbol) || ocState.underlyingKey || "NIFTY";
      openOptionChainModal(activeKey);
    });
    document.getElementById("chartOptionChainBtn").addEventListener("click", () => {
      openOptionChainModal(currentChartSymbol);
    });
    document.getElementById("openBrokerModalBtn").addEventListener("click", openBrokerModal);
    document.getElementById("openFundsModalBtn").addEventListener("click", openFundsModal);
    document.getElementById("manageFundsQuickBtn").addEventListener("click", openFundsModal);
    document.getElementById("journalFundsBtn").addEventListener("click", openFundsModal);

    document.getElementById("toggleThemeBtn").addEventListener("click", () => {
      state.theme = state.theme === "dark" ? "light" : "dark";
      applyTheme(state.theme);
      saveState();
      if (currentTab === "chart") drawChart();
      if (ocState.isOpen && ocState.snapshot) renderOptionChainOiChart(ocState.snapshot);
    });

    document.getElementById("toggleNotifBtn").addEventListener("click", async () => {
      if (!state.notificationsEnabled) {
        if ("Notification" in window && Notification.permission === "default") {
          const perm = await Notification.requestPermission();
          if (perm !== "granted") {
            showToast("Browser notification permission denied.", "warn");
            return;
          }
        }
        state.notificationsEnabled = true;
        showToast("Browser Trade & Signal Notifications enabled!", "success");
      } else {
        state.notificationsEnabled = false;
        showToast("Browser notifications paused.", "info");
      }
      saveState();
      renderTopMetrics();
    });

    document.getElementById("signalNotifToggle").addEventListener("change", async (e) => {
      if (e.target.checked) {
        if ("Notification" in window && Notification.permission === "default") {
          await Notification.requestPermission();
        }
        state.notificationsEnabled = true;
        state.signalNotificationsEnabled = true;
        showToast("Signal browser alerts enabled.", "success");
      } else {
        state.signalNotificationsEnabled = false;
      }
      saveState();
      renderTopMetrics();
    });

    // Watchlist filters
    document.getElementById("watchlistSearch").addEventListener("input", (e) => {
      currentSearch = e.target.value;
      renderWatchlist();
    });
    document.querySelectorAll("#segmentFilters .pill").forEach((pill) => {
      pill.addEventListener("click", () => {
        currentSegmentFilter = pill.dataset.seg;
        document.querySelectorAll("#segmentFilters .pill").forEach((p) => p.classList.toggle("active", p === pill));
        renderWatchlist();
      });
    });

    // Chart Timeframe & Tools
    document.querySelectorAll("#tfGroup .tf-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentTf = btn.dataset.tf;
        document.querySelectorAll("#tfGroup .tf-btn").forEach((b) => b.classList.toggle("active", b === btn));
        chartPanOffset = 0;
        measurePointA = null;
        measurePointB = null;
        loadRealCandlesForChart(currentChartSymbol, currentTf);
        drawChart();
      });
    });

    document.getElementById("chartZoomInBtn").addEventListener("click", () => {
      chartZoomCount = Math.max(15, Math.round(chartZoomCount * 0.78));
      drawChart();
    });
    document.getElementById("chartZoomOutBtn").addEventListener("click", () => {
      chartZoomCount = Math.min(180, Math.round(chartZoomCount * 1.28));
      drawChart();
    });
    document.getElementById("chartResetZoomBtn").addEventListener("click", () => {
      chartZoomCount = 72;
      chartPanOffset = 0;
      measurePointA = null;
      measurePointB = null;
      drawChart();
    });
    document.getElementById("chartMeasureBtn").addEventListener("click", (e) => {
      chartMeasureMode = !chartMeasureMode;
      e.currentTarget.classList.toggle("active-tool", chartMeasureMode);
      if (!chartMeasureMode) {
        measurePointA = null;
        measurePointB = null;
      } else {
        showToast("Range Measure active: Click first bar, then second bar on chart.", "info");
      }
      drawChart();
    });
    document.getElementById("chartExpandBtn").addEventListener("click", () => {
      isChartExpanded = !isChartExpanded;
      document.getElementById("chartWrapper").classList.toggle("chart-expanded", isChartExpanded);
      document.getElementById("chartExpandBtn").textContent = isChartExpanded ? "✕ Collapse" : "⛶ Expand";
      setTimeout(drawChart, 40);
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && isChartExpanded) {
        isChartExpanded = false;
        document.getElementById("chartWrapper").classList.remove("chart-expanded");
        document.getElementById("chartExpandBtn").textContent = "⛶ Expand";
        setTimeout(drawChart, 40);
      }
    });

    document.getElementById("chartClickTradeBtn")?.addEventListener("click", (e) => {
      chartClickTradeMode = !chartClickTradeMode;
      e.currentTarget.classList.toggle("active-tool", chartClickTradeMode);
      if (!chartClickTradeMode) closeClickOrderOverlay();
      else {
        chartMeasureMode = false;
        document.getElementById("chartMeasureBtn")?.classList.remove("active-tool");
        showToast("Click-to-Trade active: Click any price level on chart to place Buy/Sell order.", "info");
      }
      drawChart();
    });

    document.getElementById("ccoCloseBtn")?.addEventListener("click", closeClickOrderOverlay);
    document.getElementById("ccoLotsDec")?.addEventListener("click", () => {
      const inp = document.getElementById("ccoLotsInput");
      if (inp) inp.value = String(Math.max(1, (Number(inp.value) || 1) - 1));
      refreshClickOrderOverlayLabels();
    });
    document.getElementById("ccoLotsInc")?.addEventListener("click", () => {
      const inp = document.getElementById("ccoLotsInput");
      if (inp) inp.value = String(Math.min(100, (Number(inp.value) || 1) + 1));
      refreshClickOrderOverlayLabels();
    });
    document.getElementById("ccoLotsInput")?.addEventListener("input", refreshClickOrderOverlayLabels);
    document.getElementById("ccoBuyBtn")?.addEventListener("click", () => submitClickChartOrder("BUY"));
    document.getElementById("ccoSellBtn")?.addEventListener("click", () => submitClickChartOrder("SELL"));

    // Indices Stop Chart index switcher & click-on-strike interaction
    document.querySelectorAll("#iscIndexPills .pill").forEach((pill) => {
      pill.addEventListener("click", () => {
        loadIndicesStopChart(pill.dataset.iscIdx, true);
      });
    });
    document.getElementById("iscRefreshBtn")?.addEventListener("click", () => {
      loadIndicesStopChart(iscState.selectedIndex, true);
    });
    document.getElementById("indicesStopChartBars")?.addEventListener("click", (e) => {
      const row = e.target.closest(".isc-strike-row");
      if (!row) return;
      const strike = Number(row.dataset.iscStrike);
      const sym = row.dataset.iscSymbol;
      if (sym && market.has(sym) && currentChartSymbol !== sym) {
        currentChartSymbol = sym;
        chartPanOffset = 0;
        loadRealCandlesForChart(currentChartSymbol, currentTf);
        drawChart();
      }
      if (Number.isFinite(strike) && strike > 0 && lastChartGeom) {
        const yPx = Math.max(lastChartGeom.padTop + 10, Math.min(lastChartGeom.padTop + lastChartGeom.plotH - 10, lastChartGeom.yFor(strike)));
        openClickOrderOverlay(strike, lastChartGeom.padLeft + lastChartGeom.plotW * 0.45, yPx);
      }
    });

    document.getElementById("toggleEma").addEventListener("change", drawChart);
    document.getElementById("toggleVwap").addEventListener("change", drawChart);
    document.getElementById("toggleZones")?.addEventListener("change", drawChart);
    // A small door for web/mtfa-ui.js, which lives outside this closure.
    window.PaperPulseApp = {
      currentChart: () => ({ symbol: currentChartSymbol, tf: currentTf }),
      fetchHistory: async (symbol, tf) => {
        const inst = market.get(symbol);
        return inst ? fetchHistoryCandles(inst, tf) : null;
      },
      toast: (msg, type) => showToast(msg, type),
    };
    document.getElementById("chartBuyBtn").addEventListener("click", () => openOrderModal(currentChartSymbol, "BUY"));
    document.getElementById("chartSellBtn").addEventListener("click", () => openOrderModal(currentChartSymbol, "SELL"));

    // Canvas wheel zoom, drag pan, crosshair, range measurement & click-to-order overlay
    const canvas = document.getElementById("candleCanvas");
    canvas.addEventListener("wheel", (e) => {
      e.preventDefault();
      chartZoomCount = e.deltaY < 0
        ? Math.max(15, Math.round(chartZoomCount * 0.88))
        : Math.min(180, Math.round(chartZoomCount * 1.14));
      drawChart();
    }, { passive: false });

    canvas.addEventListener("mousedown", (e) => {
      const rect = canvas.getBoundingClientRect();
      const x = e.clientX - rect.left;
      const y = e.clientY - rect.top;

      if (chartMeasureMode && lastChartGeom) {
        const localIdx = Math.max(0, Math.min(lastChartGeom.slice.length - 1, Math.floor((x - lastChartGeom.padLeft) / lastChartGeom.stepX)));
        const bar = lastChartGeom.slice[localIdx];
        const pt = { barIdx: lastChartGeom.startIdx + localIdx, price: lastChartGeom.pFor(y), time: bar ? bar.time : Date.now() };
        if (!measurePointA || (measurePointA && measurePointB)) {
          measurePointA = pt;
          measurePointB = null;
        } else {
          measurePointB = pt;
        }
        drawChart();
        return;
      }

      isDraggingChart = true;
      dragStartX = e.clientX;
      dragStartY = e.clientY;
      dragMovedPx = 0;
      dragStartOffset = chartPanOffset;
    });

    window.addEventListener("mousemove", (e) => {
      const rect = canvas.getBoundingClientRect();
      const x = e.clientX - rect.left;
      const y = e.clientY - rect.top;
      if (isDraggingChart && lastChartGeom) {
        const dx = e.clientX - dragStartX;
        const dy = e.clientY - dragStartY;
        dragMovedPx = Math.max(dragMovedPx, Math.hypot(dx, dy));
        if (dragMovedPx >= 4) {
          const barsDelta = Math.round(dx / Math.max(4, lastChartGeom.stepX));
          chartPanOffset = Math.max(0, dragStartOffset + barsDelta);
          drawChart();
        }
      } else if (currentTab === "chart" && x >= 0 && x <= rect.width && y >= 0 && y <= rect.height) {
        hoverCrosshair = { x, y };
        drawChart();
      }
    });

    window.addEventListener("mouseup", (e) => {
      const wasDragging = isDraggingChart;
      const moved = dragMovedPx;
      isDraggingChart = false;
      if (wasDragging && moved < 5 && chartClickTradeMode && !chartMeasureMode && lastChartGeom && e.target === canvas) {
        const rect = canvas.getBoundingClientRect();
        const x = e.clientX - rect.left;
        const y = e.clientY - rect.top;
        if (x >= lastChartGeom.padLeft && x <= lastChartGeom.padLeft + lastChartGeom.plotW &&
            y >= lastChartGeom.padTop && y <= lastChartGeom.padTop + lastChartGeom.plotH) {
          const tappedPrice = lastChartGeom.pFor(y);
          openClickOrderOverlay(tappedPrice, x, y);
        }
      }
    });
    canvas.addEventListener("mouseleave", () => { hoverCrosshair = null; if (currentTab === "chart") drawChart(); });
    window.addEventListener("resize", () => { if (currentTab === "chart") drawChart(); });

    // Signals sub-tabs & filters
    document.querySelectorAll("#signalSubTabs .subtab-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentSignalSubTab = btn.dataset.subtab;
        document.querySelectorAll("#signalSubTabs .subtab-btn").forEach((b) => b.classList.toggle("active", b === btn));
        document.getElementById("signalsActivePane").style.display = currentSignalSubTab === "active" ? "block" : "none";
        document.getElementById("signalsHistoryPane").style.display = currentSignalSubTab === "history" ? "block" : "none";
      });
    });

    document.querySelectorAll("#signalCategoryFilter .pill").forEach((pill) => {
      pill.addEventListener("click", () => {
        currentSignalCategory = pill.dataset.cat;
        document.querySelectorAll("#signalCategoryFilter .pill").forEach((p) => p.classList.toggle("active", p === pill));
        renderSignals();
      });
    });

    document.querySelectorAll("#signalDirectionFilter .pill").forEach((pill) => {
      pill.addEventListener("click", () => {
        currentSignalDir = pill.dataset.dir;
        document.querySelectorAll("#signalDirectionFilter .pill").forEach((p) => p.classList.toggle("active", p === pill));
        renderSignals();
      });
    });

    document.getElementById("rescanSignalsBtn").addEventListener("click", () => {
      scanSignals(true);
      renderAllViews();
      showToast(`Signals rescanned (${activeSignals.length} active)`, "info");
    });

    document.getElementById("clearSignalHistoryBtn").addEventListener("click", () => {
      state.signalRecords = [];
      saveState();
      renderAllViews();
      showToast("Signal performance history cleared.", "info");
    });

    // Positions batch actions
    document.getElementById("simSquareOffBtn").addEventListener("click", () => {
      const intraday = state.positions.filter((p) => p.product === "INTRADAY");
      if (intraday.length === 0) {
        showToast("No Intraday positions to square off.", "info");
        return;
      }
      intraday.forEach((p) => {
        const inst = market.get(p.symbol);
        if (inst) closePositionInternal(p, p.qty, inst.ltp, `Intraday Square-Off (${getIntradaySquareOffInfo(inst).label})`);
      });
      renderAllViews();
    });

    document.getElementById("squareOffAllBtn").addEventListener("click", () => {
      if (state.positions.length === 0) return;
      [...state.positions].forEach((p) => {
        const inst = market.get(p.symbol);
        if (inst) closePositionInternal(p, p.qty, inst.ltp, "Square Off All");
      });
      renderAllViews();
    });

    // Orders filter
    document.querySelectorAll("#orderStatusFilter .pill").forEach((pill) => {
      pill.addEventListener("click", () => {
        currentOrderFilter = pill.dataset.status;
        document.querySelectorAll("#orderStatusFilter .pill").forEach((p) => p.classList.toggle("active", p === pill));
        renderOrders();
      });
    });

    // Journal sub-tabs
    document.querySelectorAll("#journalSubTabs .subtab-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentJournalSubTab = btn.dataset.jsub;
        document.querySelectorAll("#journalSubTabs .subtab-btn").forEach((b) => b.classList.toggle("active", b === btn));
        document.getElementById("journalTradesPane").style.display = currentJournalSubTab === "trades" ? "block" : "none";
        document.getElementById("journalCapitalPane").style.display = currentJournalSubTab === "capital" ? "block" : "none";
      });
    });

    // Delegated table & card clicks
    document.addEventListener("click", (e) => {
      const btn = e.target.closest("[data-action]");
      if (!btn) return;
      const action = btn.dataset.action;

      if (action === "trade") {
        openOrderModal(btn.dataset.symbol, btn.dataset.side || "BUY");
      } else if (action === "option-chain") {
        openOptionChainModal(btn.dataset.symbol);
      } else if (action === "oc-trade-leg") {
        openOptionContractTicket(btn.dataset.strike, btn.dataset.optType);
      } else if (action === "chart") {
        currentChartSymbol = btn.dataset.symbol;
        document.getElementById("chartSymbolSelect").value = currentChartSymbol;
        syncChartOptionChainButton();
        renderChartPerformanceTab();
        document.querySelector('.nav-tab[data-tab="chart"]').click();
      } else if (action === "signal-trade") {
        const sig = activeSignals.find((s) => s.id === btn.dataset.sigId);
        if (sig) {
          openOrderModal(sig.symbol, sig.direction === "LONG" ? "BUY" : "SELL", {
            sl: sig.sl,
            t1: sig.t1,
            product: sig.isBtst ? "CARRY_FORWARD" : "INTRADAY",
          });
        }
      } else if (action === "average-pos") {
        openAveragePositionModal(btn.dataset.posId);
      } else if (action === "edit-sl") {
        const pos = state.positions.find((p) => p.id === btn.dataset.posId);
        if (!pos) return;
        const newSl = window.prompt(`Enter Stop Loss price for ${pos.symbol} (leave blank to clear):`, pos.stopLoss ?? "");
        if (newSl === null) return;
        const newTgt = window.prompt(`Enter Target price for ${pos.symbol} (leave blank to clear):`, pos.target ?? "");
        if (newTgt === null) return;
        pos.stopLoss = Number(newSl) > 0 ? Number(newSl) : null;
        pos.target = Number(newTgt) > 0 ? Number(newTgt) : null;
        saveState();
        renderPositions();
        showToast(`Updated SL/Target for ${pos.symbol}`, "success");
      } else if (action === "convert-cf") {
        const pos = state.positions.find((p) => p.id === btn.dataset.posId);
        if (pos) {
          pos.product = "CARRY_FORWARD";
          saveState();
          renderPositions();
          showToast(`${pos.symbol} converted to Carry Forward / Overnight`, "info");
        }
      } else if (action === "exit-pos") {
        const pos = state.positions.find((p) => p.id === btn.dataset.posId);
        const inst = pos && market.get(pos.symbol);
        if (pos && inst) {
          closePositionInternal(pos, pos.qty, inst.ltp, "Manual Exit");
          renderAllViews();
        }
      } else if (action === "modify-order") {
        openModifyOrderModal(btn.dataset.orderId);
      } else if (action === "cancel-order") {
        const order = state.orders.find((o) => o.id === btn.dataset.orderId && o.status === "PENDING");
        if (order) {
          order.status = "CANCELLED";
          saveState();
          renderAllViews();
          showToast(`Cancelled pending order for ${order.symbol}`, "warn");
        }
      }
    });

    // Journal note editing
    document.getElementById("journalBody").addEventListener("change", (e) => {
      if (e.target.matches(".note-input")) {
        const rec = state.journal.find((j) => j.id === e.target.dataset.noteId);
        if (rec) {
          rec.note = e.target.value;
          saveState();
        }
      }
    });

    // Order Modal bindings
    const closeOrderModal = () => document.getElementById("orderModalBackdrop").classList.remove("open");
    document.getElementById("closeOrderModal").addEventListener("click", closeOrderModal);
    document.getElementById("cancelOrderModalBtn").addEventListener("click", closeOrderModal);
    document.getElementById("sideBuyBtn").addEventListener("click", () => { orderModalSide = "BUY"; syncOrderModalUi(); });
    document.getElementById("sideSellBtn").addEventListener("click", () => { orderModalSide = "SELL"; syncOrderModalUi(); });
    // orderStopLoss / orderTarget feed the risk check, so the preview follows them too
    ["orderProduct", "orderType", "orderLots", "orderLimitPrice", "orderTriggerPrice",
     "orderStopLoss", "orderTarget"].forEach((id) => {
      document.getElementById(id).addEventListener("input", syncOrderModalUi);
      document.getElementById(id).addEventListener("change", syncOrderModalUi);
    });
    document.getElementById("submitOrderBtn").addEventListener("click", () => {
      const res = placeOrder({
        symbol: orderModalSymbol,
        side: orderModalSide,
        product: document.getElementById("orderProduct").value,
        orderType: document.getElementById("orderType").value,
        lots: document.getElementById("orderLots").value,
        limitPrice: document.getElementById("orderLimitPrice").value,
        triggerPrice: document.getElementById("orderTriggerPrice").value,
        stopLoss: document.getElementById("orderStopLoss").value,
        target: document.getElementById("orderTarget").value,
      });
      if (!res.ok) showToast(res.error, "error");
      else closeOrderModal();
    });

    // Modify Pending Order Modal bindings
    const closeModModal = () => document.getElementById("modifyOrderModalBackdrop").classList.remove("open");
    document.getElementById("closeModifyOrderModal").addEventListener("click", closeModModal);
    document.getElementById("cancelModifyOrderBtn").addEventListener("click", closeModModal);
    document.getElementById("modOrderLots").addEventListener("input", updateModifyOrderHint);
    document.getElementById("saveModifyOrderBtn").addEventListener("click", () => {
      const res = modifyPendingOrder(modifyOrderId, {
        lots: document.getElementById("modOrderLots").value,
        limitPrice: document.getElementById("modOrderLimit").value,
        triggerPrice: document.getElementById("modOrderTrigger").value,
        stopLoss: document.getElementById("modOrderSl").value,
        target: document.getElementById("modOrderTarget").value,
      });
      if (!res.ok) showToast(res.error, "error");
      else closeModModal();
    });

    // Average Position Modal bindings
    const closeAvgModal = () => document.getElementById("averagePosModalBackdrop").classList.remove("open");
    document.getElementById("closeAveragePosModal").addEventListener("click", closeAvgModal);
    document.getElementById("cancelAveragePosBtn").addEventListener("click", closeAvgModal);
    document.getElementById("avgAddLots").addEventListener("input", updateAveragePreview);
    document.getElementById("avgExecPrice").addEventListener("input", updateAveragePreview);
    document.getElementById("confirmAveragePosBtn").addEventListener("click", () => {
      const res = averageRunningPosition(
        averagePosId,
        document.getElementById("avgAddLots").value,
        document.getElementById("avgExecPrice").value
      );
      if (!res.ok) showToast(res.error, "error");
      else closeAvgModal();
    });

    // Capital / Funds Modal bindings
    const closeFundsModal = () => document.getElementById("fundsModalBackdrop").classList.remove("open");
    document.getElementById("closeFundsModal").addEventListener("click", closeFundsModal);
    document.getElementById("cancelFundsModalBtn").addEventListener("click", closeFundsModal);
    ["fundModeAdd", "fundModeReduce", "fundModeReset"].forEach((id) => {
      document.getElementById(id).addEventListener("click", (e) => {
        fundsMode = e.currentTarget.dataset.fundMode;
        syncFundsModalUi();
      });
    });
    document.querySelectorAll("#quickFundAmounts .pill").forEach((p) => {
      p.addEventListener("click", () => {
        document.getElementById("fundAmountInput").value = p.dataset.amt;
        syncFundsModalUi();
      });
    });
    document.getElementById("fundAmountInput").addEventListener("input", syncFundsModalUi);
    document.getElementById("submitFundsBtn").addEventListener("click", () => {
      const res = applyCapitalAction(
        fundsMode,
        document.getElementById("fundAmountInput").value,
        document.getElementById("fundNoteInput").value
      );
      if (!res.ok) showToast(res.error, "error");
      else {
        document.getElementById("fundNoteInput").value = "";
        closeFundsModal();
      }
    });

    // Broker Modal bindings
    const closeBrokerModal = () => document.getElementById("brokerModalBackdrop").classList.remove("open");
    if (Angel) {
      document.getElementById("angelConnectBtn").addEventListener("click", connectAngel);
      document.getElementById("angelTotp").addEventListener("keydown", (e) => { if (e.key === "Enter") connectAngel(); });
      document.getElementById("angelLogoutBtn").addEventListener("click", () => {
        Angel.logout();
        onAngelSessionChanged();
        showToast("Logged out of Angel One. Indian data uses the public relays again.", "info");
      });
      Angel.onChange(() => renderAngelStatus());
    }
    document.getElementById("closeBrokerModal").addEventListener("click", closeBrokerModal);
    document.querySelectorAll("[data-broker-oauth]").forEach((btn) => {
      btn.addEventListener("click", () => launchBrokerOAuth(btn.dataset.brokerOauth));
    });
    document.getElementById("disconnectBrokerBtn").addEventListener("click", () => {
      state.broker = { provider: "PUBLIC_FREE", apiKey: "", accessToken: "", connectedAt: null };
      saveState();
      updateFeedStatusPill();
      renderBrokerStatusBox();
      showToast("Switched to Free Public Live Feeds (Binance + NSE/BSE/MCX)", "info");
    });
    document.getElementById("saveBrokerBtn").addEventListener("click", () => {
      state.broker = {
        provider: document.getElementById("brokerSelect").value,
        apiKey: document.getElementById("brokerApiKey").value.trim(),
        accessToken: document.getElementById("brokerAccessToken").value.trim(),
        connectedAt: Date.now(),
      };
      saveState();
      updateFeedStatusPill();
      showToast("Broker settings saved.", "success");
      closeBrokerModal();
    });

    // Option Chain Modal bindings
    document.getElementById("closeOptionChainModal").addEventListener("click", closeOptionChainModal);
    document.getElementById("cancelOptionChainModalBtn").addEventListener("click", closeOptionChainModal);
    document.getElementById("optionChainModalBackdrop").addEventListener("click", (e) => {
      if (e.target.id === "optionChainModalBackdrop") closeOptionChainModal();
    });
    document.getElementById("ocUnderlyingSelect").addEventListener("change", (e) => {
      fetchOptionChainData(e.target.value, null);
    });
    document.getElementById("ocExpirySelect").addEventListener("change", (e) => {
      fetchOptionChainData(ocState.underlyingKey, e.target.value);
    });
    document.querySelectorAll("#ocViewModeToggle [data-oc-view]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const nextView = btn.dataset.ocView === "greeks" ? "greeks" : "oi";
        if (ocState.viewMode === nextView) return;
        ocState.viewMode = nextView;
        document.querySelectorAll("#ocViewModeToggle [data-oc-view]").forEach((b) => {
          const active = b === btn;
          b.classList.toggle("active", active);
          b.setAttribute("aria-selected", active ? "true" : "false");
        });
        renderOptionChainModal();
      });
    });
    document.getElementById("ocRangeSelect").addEventListener("change", (e) => {
      ocState.strikeRadius = Number(e.target.value) || 5;
      renderOptionChainModal();
    });
    document.getElementById("ocRefreshBtn").addEventListener("click", () => {
      fetchOptionChainData(ocState.underlyingKey, ocState.selectedExpiry);
    });
    document.getElementById("ocOpenChartBtn").addEventListener("click", () => {
      const cfg = getOcConfig(ocState.underlyingKey);
      closeOptionChainModal();
      if (cfg.marketSym && market.has(cfg.marketSym)) {
        currentChartSymbol = cfg.marketSym;
        document.getElementById("chartSymbolSelect").value = currentChartSymbol;
        syncChartOptionChainButton();
        document.querySelector('.nav-tab[data-tab="chart"]').click();
      } else {
        showToast(`${cfg.label} spot chart is tracked via NSE option chain spot price.`, "info");
      }
    });
    window.addEventListener("resize", () => {
      if (ocState.isOpen && ocState.snapshot) renderOptionChainOiChart(ocState.snapshot);
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && ocState.isOpen) closeOptionChainModal();
    });
  }

  // =========================================================================
  // 13. STRATEGY WORKBENCH
  //     UI for the five engines in strategy.js that the order ticket does not
  //     already use: the setup scanner, the outcome simulator, the tax-lot
  //     tracker, the rebalancer and the metric screener.
  // =========================================================================

  // The engine's bar shape is {o,h,l,c,v}; this app's candles are
  // {open,high,low,close,volume}. Adapt at the boundary rather than teaching
  // the engines a second shape.
  function engineBars(candles) {
    return candles.map((c) => ({ o: c.open, h: c.high, l: c.low, c: c.close, v: c.volume }));
  }

  function dailyCloses(symbol) {
    return getCandles(symbol, "1D").map((c) => c.close);
  }

  function screenableInstruments(segment) {
    return Array.from(market.values()).filter((inst) => {
      if (inst.type === "INDEX") return false;
      if (segment && segment !== "ALL" && inst.segment !== segment) return false;
      return true;
    });
  }

  // What the topbar calls "Avail Margin": capital is not debited by a
  // position's notional here, so cash on its own overstates what is free.
  function freeMargin() {
    return state.capital + getTotalUnrealisedPnl() - getUsedMargin();
  }

  function deliveryHoldings() {
    const held = {};
    state.positions
      .filter((p) => p.product === "CARRY_FORWARD" && p.side === "BUY" && p.qty > 0)
      .forEach((p) => { held[p.symbol] = (held[p.symbol] || 0) + p.qty; });
    return held;
  }

  // getIstParts().date is shifted so the *local* getters read as IST wall clock;
  // note its .day field is the day of the WEEK, so it is no use here.
  function isoFromTs(ts) {
    const d = getIstParts(new Date(ts)).date;
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  }

  function isoToday() {
    return isoFromTs(Date.now());
  }

  function renderStrategy() {
    if (!window.PaperPulseStrategy) return;
    if (currentStrategySubTab === "scanner") renderScanner();
    else if (currentStrategySubTab === "trailing") renderTrailingAtrPane();
    else if (currentStrategySubTab === "simulator") renderSimulatorInputs();
    else if (currentStrategySubTab === "taxlots") renderTaxLots();
    else if (currentStrategySubTab === "rebalance") renderRebalanceTargets();
    else if (currentStrategySubTab === "screener") renderScreenerRules();
  }

  // ----------------------------------------------------------- trailing ATR calculator
  let lastWebTrailingPlan = null;

  function renderTrailingAtrPane() {
    const posSel = document.getElementById("trailPositionSelect");
    const symSel = document.getElementById("trailSymbolSelect");
    if (!posSel || !symSel) return;

    const prevPosVal = posSel.value;
    const posOptions = [`<option value="">Manual symbol (no open position)</option>`]
      .concat(state.positions.map((p) => {
        const pnl = getPositionPnl(p);
        return `<option value="${esc(p.id)}">${esc(p.symbol)} · ${p.side} ${p.qty} @ ${p.avgEntry.toFixed(2)} (${pnl >= 0 ? "+" : ""}${fmtInr(pnl)})</option>`;
      }));
    posSel.innerHTML = posOptions.join("");
    if (prevPosVal && state.positions.some((p) => p.id === prevPosVal)) {
      posSel.value = prevPosVal;
    } else if (!prevPosVal && state.positions.length > 0 && !document.getElementById("trailEntry").value) {
      posSel.value = state.positions[0].id;
    }

    if (symSel.options.length === 0) {
      symSel.innerHTML = Array.from(market.values())
        .map((i) => `<option value="${esc(i.symbol)}">${esc(i.symbol)} — ${esc(i.name)}</option>`)
        .join("");
      symSel.value = "NIFTY50";
    }

    const applyBtn = document.getElementById("trailApplyPosBtn");
    if (applyBtn) applyBtn.style.display = posSel.value ? "inline-flex" : "none";

    if (!document.getElementById("trailEntry").value) {
      syncTrailingInputsFromSelection();
    } else {
      runWebTrailingAtrCalc();
    }
  }

  function syncTrailingInputsFromSelection() {
    const Strategy = window.PaperPulseStrategy;
    const posId = document.getElementById("trailPositionSelect")?.value || "";
    const pos = state.positions.find((p) => p.id === posId);
    const symSel = document.getElementById("trailSymbolSelect");
    const symbol = pos ? pos.symbol : (symSel?.value || "NIFTY50");
    if (pos && symSel) symSel.value = pos.symbol;
    const inst = market.get(symbol);
    if (!inst) return;

    const tf = document.getElementById("trailTimeframe")?.value || "5m";
    const period = Math.max(5, Math.min(50, Number(document.getElementById("trailAtrPeriod")?.value) || 14));
    const bars = getCandles(symbol, tf);
    let atr = Strategy ? Strategy.computeWilderAtr(bars, period) : calcAtr(bars, period);
    if (!(atr > 0)) atr = Math.max(inst.tickSize, inst.ltp * 0.008);

    document.getElementById("trailSide").value = pos ? (pos.side === "BUY" ? "long" : "short") : document.getElementById("trailSide").value;
    document.getElementById("trailEntry").value = (pos ? pos.avgEntry : inst.ltp).toFixed(2);
    document.getElementById("trailLtp").value = inst.ltp.toFixed(2);
    document.getElementById("trailQty").value = String(pos ? pos.qty : Math.max(1, inst.lotSize || 1));
    document.getElementById("trailAtrVal").value = atr.toFixed(2);

    const applyBtn = document.getElementById("trailApplyPosBtn");
    if (applyBtn) applyBtn.style.display = pos ? "inline-flex" : "none";

    runWebTrailingAtrCalc();
  }

  function runWebTrailingAtrCalc() {
    const Strategy = window.PaperPulseStrategy;
    const host = document.getElementById("trailResults");
    if (!Strategy || !host) return;

    const posId = document.getElementById("trailPositionSelect")?.value || "";
    const pos = state.positions.find((p) => p.id === posId);
    const symbol = pos ? pos.symbol : (document.getElementById("trailSymbolSelect")?.value || "NIFTY50");
    const inst = market.get(symbol);
    const cur = inst ? inst.currency : "₹";

    try {
      const plan = Strategy.planTrailingAtr({
        symbol,
        isLong: document.getElementById("trailSide").value !== "short",
        entryPrice: Number(document.getElementById("trailEntry").value),
        currentLtp: Number(document.getElementById("trailLtp").value),
        quantity: Number(document.getElementById("trailQty").value) || 1,
        atr: Number(document.getElementById("trailAtrVal").value),
        tickSize: inst ? inst.tickSize : 0.05,
        currentStopLoss: pos ? pos.stopLoss : null,
        currentTarget: pos ? pos.target : null,
        slAtrMultiplier: Number(document.getElementById("trailSlMult").value) || 1.5,
        tslStepAtrMultiplier: Number(document.getElementById("trailTslStepMult").value) || 0.5,
        targetAtrMultiplier: Number(document.getElementById("trailTargetMult").value) || 2.5,
        trailingTargetStepAtrMultiplier: Number(document.getElementById("trailTargetStepMult").value) || 0.75,
        activationProfitAtr: Number(document.getElementById("trailBeMult").value) || 1.0,
        autoAdaptVolatility: Boolean(document.getElementById("trailAutoAdapt").checked),
      });
      lastWebTrailingPlan = plan;

      const signed = (v) => `${v >= 0 ? "+" : "-"}${cur}${Math.abs(v).toFixed(2)}`;
      const ladderRows = plan.stepLadder.map((s) => `
        <tr>
          <td class="mono">#${s.step}</td>
          <td class="num mono">${fmtPrice(s.triggerPrice, cur)}</td>
          <td class="num mono text-neg">${fmtPrice(s.newStopLoss, cur)}</td>
          <td class="num mono text-pos">${fmtPrice(s.newTrailingTarget, cur)}</td>
          <td class="num mono ${s.lockedPnl >= 0 ? "text-pos" : "text-neg"}">${signed(s.lockedPnl)}</td>
        </tr>
      `).join("");

      host.innerHTML = `
        <div class="strategy-card">
          <div class="strategy-card-head">
            <h3>${esc(plan.symbol)} · ${plan.isLong ? "LONG" : "SHORT"} Optimal ATR Trailing Plan (${esc(plan.regime.label)} · ${plan.atrPercentOfLtp}% ATR · ${plan.regimeScaleApplied}×)</h3>
          </div>
          <div class="strategy-kpis">
            <div class="strategy-kpi"><span>Dynamic Trailing SL</span><strong class="mono text-neg">${fmtPrice(plan.dynamicTrailingStopLoss, cur)}</strong><small>Optimal Step: ${fmtPrice(plan.optimalTslStepDistance, cur)} (${plan.optimalTslStepPercent}%)</small></div>
            <div class="strategy-kpi"><span>Optimal Trailing Target</span><strong class="mono text-pos">${fmtPrice(plan.optimalTargetPrice, cur)}</strong><small>Trail Step: ${fmtPrice(plan.optimalTargetStepDistance, cur)} (${plan.optimalTargetStepPercent}%)</small></div>
            <div class="strategy-kpi"><span>Breakeven Lock Trigger</span><strong class="mono">${fmtPrice(plan.breakevenTriggerPrice, cur)}</strong><small>${plan.isBreakevenLocked ? "Breakeven LOCKED" : "Pending move to lock BE"}</small></div>
            <div class="strategy-kpi"><span>Risk : Reward &amp; Locked P&amp;L</span><strong class="mono">1 : ${plan.riskRewardRatio}</strong><small>At SL: ${signed(plan.lockedPnlAtStop)} | At Tgt: ${signed(plan.projectedPnlAtTarget)}</small></div>
          </div>
          <div class="table-wrap" style="margin-top: 12px;">
            <table class="data-table">
              <thead>
                <tr>
                  <th>Step</th>
                  <th class="num">LTP Trigger</th>
                  <th class="num">New Trailing SL</th>
                  <th class="num">New Trailing Target</th>
                  <th class="num">Locked P&amp;L</th>
                </tr>
              </thead>
              <tbody>${ladderRows}</tbody>
            </table>
          </div>
        </div>
      `;
    } catch (err) {
      lastWebTrailingPlan = null;
      host.innerHTML = `<div class="strategy-card"><p class="text-neg">${esc(err.message || "Unable to compute ATR trailing plan.")}</p></div>`;
    }
  }

  // ----------------------------------------------------------- setup scanner

  function renderScanner() {
    const Strategy = window.PaperPulseStrategy;
    const body = document.getElementById("scannerBody");
    const orBars = Math.max(1, Number(document.getElementById("scannerOrBars").value) || 3);
    const volXRaw = Number(document.getElementById("scannerVolX").value);
    const volX = volXRaw > 0 ? volXRaw : null;
    const onlySetups = document.getElementById("scannerOnlySetups").checked;

    const rows = [];
    let shortHistory = 0;

    screenableInstruments(currentScannerSegment).forEach((inst) => {
      const closes = dailyCloses(inst.symbol);
      const daily = Strategy.findDailySetups(closes);
      if (!daily) { shortHistory++; return; }

      const intraday = engineBars(getCandles(inst.symbol, "5m"));
      let orb = null;
      try {
        orb = Strategy.openingRangeBreakout(intraday, orBars, volX);
      } catch (_) { orb = null; }

      rows.push({ inst, daily, orb, could: Strategy.couldBreakOut(closes, orBars) });
    });

    const shown = onlySetups ? rows.filter((r) => r.daily.hasSetup || r.orb) : rows;
    shown.sort((a, b) => {
      const w = (r) => (r.daily.hasSetup ? 2 : 0) + (r.orb ? 1 : 0);
      return w(b) - w(a) || a.inst.symbol.localeCompare(b.inst.symbol);
    });

    document.getElementById("scannerCount").textContent = String(
      rows.filter((r) => r.daily.hasSetup || r.orb).length
    );

    const hintParts = [
      `Daily setups need at least ${Strategy.MIN_DAILY_CLOSES} completed daily closes.`,
      `Opening range = first ${orBars} bar${orBars === 1 ? "" : "s"} of the 5-minute series; a breakout must <strong>close</strong> above that high${volX ? ` on at least ${volX}× the range's average volume` : ""}.`,
    ];
    if (shortHistory > 0) {
      hintParts.push(`${shortHistory} instrument${shortHistory === 1 ? "" : "s"} skipped for want of daily history.`);
    }
    document.getElementById("scannerHint").innerHTML = hintParts.join(" ");

    if (shown.length === 0) {
      body.innerHTML = `<tr><td colspan="8" class="strategy-empty">No instrument matches. ${
        onlySetups ? "Untick &ldquo;only rows with a setup&rdquo; to see every instrument the scanner looked at." : "The scanner found no daily history to work with."
      }</td></tr>`;
      return;
    }

    body.innerHTML = shown.map((r) => {
      const inst = r.inst;
      const d = r.daily;
      const vsHigh = (inst.ltp / d.high20 - 1) * 100;
      const vsMa = (inst.ltp / d.ma20 - 1) * 100;
      const chips = d.setups.length
        ? d.setups.map((s) => {
            const cls = s === "oversold" ? "is-warn" : "is-bull";
            return `<span class="setup-chip ${cls}">${esc(Strategy.DAILY_SETUPS[s] || s)}</span>`;
          }).join("")
        : `<span class="text-muted">&mdash;</span>`;
      const orbCell = r.orb
        ? `<span class="setup-chip is-bull">bar ${r.orb.barIndex} @ ${fmtPrice(r.orb.price, inst.currency)}</span>` +
          `<span class="strategy-stat-sub">${r.orb.pctOver.toFixed(2)}% over the ${fmtPrice(r.orb.openingRangeHigh, inst.currency)} range high` +
          `${r.orb.volumeMultiple != null ? ` &middot; ${r.orb.volumeMultiple.toFixed(2)}× volume` : ""}</span>`
        : `<span class="text-muted">no close above the range high</span>`;

      return `<tr>
        <td><strong>${esc(inst.symbol)}</strong><span class="strategy-stat-sub">${esc(inst.name)}</span></td>
        <td class="num mono">${fmtPrice(inst.ltp, inst.currency)}</td>
        <td class="num mono ${d.rsi == null ? "" : d.rsi < 30 ? "text-pos" : d.rsi > 70 ? "text-neg" : ""}">${d.rsi == null ? "&mdash;" : d.rsi.toFixed(1)}</td>
        <td class="num mono ${vsHigh >= 0 ? "text-pos" : ""}">${vsHigh >= 0 ? "+" : ""}${vsHigh.toFixed(2)}%</td>
        <td class="num mono ${vsMa >= 0 ? "text-pos" : "text-neg"}">${vsMa >= 0 ? "+" : ""}${vsMa.toFixed(2)}%</td>
        <td>${chips}</td>
        <td>${orbCell}</td>
        <td class="num"><button class="btn btn-ghost btn-sm" data-scan-trade="${esc(inst.symbol)}">Ticket</button></td>
      </tr>`;
    }).join("");
  }

  // ------------------------------------------------------- outcome simulator

  // Cached so repeated renders replay the same history; "Regenerate" clears it.
  const simSeriesCache = new Map();

  function simSeries(symbol, sessionBars, regen) {
    const key = `${symbol}_${sessionBars}`;
    if (!regen && simSeriesCache.has(key)) return simSeriesCache.get(key);
    const inst = market.get(symbol);
    const live = getCandles(symbol, "5m");
    const wantBars = sessionBars * 20;
    let out;
    if (liveHistoryFetched.has(`${symbol}_5m`) && live.length >= sessionBars * 3) {
      out = { bars: live, source: `live 5-minute history (${live.length} bars)` };
    } else {
      out = {
        bars: generateSeededCandles(inst, 300, wantBars),
        source: `simulated session history (${wantBars} bars) &mdash; this instrument has no live intraday history loaded`,
      };
    }
    simSeriesCache.set(key, out);
    return out;
  }

  function simSessions(symbol, sessionBars, regen) {
    const series = simSeries(symbol, sessionBars, regen);
    const bars = engineBars(series.bars);
    const sessions = [];
    for (let i = 0; i + sessionBars <= bars.length; i += sessionBars) {
      sessions.push(bars.slice(i, i + sessionBars));
    }
    return { sessions, source: series.source };
  }

  function renderSimulatorInputs() {
    const sel = document.getElementById("simSymbol");
    if (sel.options.length === 0) {
      sel.innerHTML = screenableInstruments("ALL")
        .map((i) => `<option value="${esc(i.symbol)}">${esc(i.symbol)} — ${esc(i.name)}</option>`)
        .join("");
      sel.value = "RELIANCE";
      if (!sel.value) sel.selectedIndex = 0;
      fillSimulatorFromMarket();
    }
    updateSimSourceNote();
  }

  function updateSimSourceNote() {
    const symbol = document.getElementById("simSymbol").value;
    const sessionBars = Math.max(10, Number(document.getElementById("simSessionBars").value) || 75);
    const info = simSessions(symbol, sessionBars, false);
    document.getElementById("simSourceNote").innerHTML =
      `${info.sessions.length} session${info.sessions.length === 1 ? "" : "s"} of ${sessionBars} bars from ${info.source}.`;
  }

  function fillSimulatorFromMarket() {
    const symbol = document.getElementById("simSymbol").value;
    const inst = market.get(symbol);
    if (!inst) return;
    const atr = calcAtr(getCandles(symbol, "5m"), 14);
    const isLong = document.getElementById("simDirection").value !== "short";
    const entry = inst.ltp;
    const stop = isLong ? entry - 1.5 * atr : entry + 1.5 * atr;
    const target = isLong ? entry + 3 * atr : entry - 3 * atr;
    document.getElementById("simEntry").value = roundTick(entry, inst.tickSize).toFixed(2);
    document.getElementById("simStop").value = roundTick(stop, inst.tickSize).toFixed(2);
    document.getElementById("simTarget").value = roundTick(target, inst.tickSize).toFixed(2);
    document.getElementById("simStopRuleValue").value = ((1.5 * atr) / entry * 100).toFixed(2);
  }

  function runSimulation() {
    const Strategy = window.PaperPulseStrategy;
    const host = document.getElementById("simResults");
    const symbol = document.getElementById("simSymbol").value;
    const inst = market.get(symbol);
    const isLong = document.getElementById("simDirection").value !== "short";
    const entry = Number(document.getElementById("simEntry").value);
    const stop = Number(document.getElementById("simStop").value);
    const target = Number(document.getElementById("simTarget").value);
    const sessionBars = Math.max(10, Number(document.getElementById("simSessionBars").value) || 75);
    const orBars = Math.max(1, Number(document.getElementById("simOrBars").value) || 3);
    const fromBar = Math.max(1, Number(document.getElementById("simFromBar").value) || 6);
    const replays = Math.max(100, Number(document.getElementById("simReplays").value) || 10000);
    const seed = Number(document.getElementById("simSeed").value) || 19;
    const stopRuleKind = document.getElementById("simStopRule").value;
    const stopRuleValue = Number(document.getElementById("simStopRuleValue").value);

    const risk = isLong ? entry - stop : stop - entry;
    if (!(risk > 0)) {
      host.innerHTML = `<div class="strategy-card"><div class="strategy-empty">A ${isLong ? "long" : "short"} needs its stop ${isLong ? "below" : "above"} the entry. Entry ${entry}, stop ${stop}.</div></div>`;
      return;
    }

    const info = simSessions(symbol, sessionBars, false);
    if (info.sessions.length === 0) {
      host.innerHTML = `<div class="strategy-card"><div class="strategy-empty">No complete session of ${sessionBars} bars is available for ${esc(symbol)}.</div></div>`;
      return;
    }

    const pool = Strategy.buildPool(info.sessions, sessionBars);
    const mc = Strategy.monteCarlo({
      pool, fromBar, toBar: sessionBars - 1, isLong, entry, stop, target, replays, seed,
    });
    const replay = Strategy.historyReplay({
      sessions: info.sessions, rangeBars: orBars, targetR: (isLong ? target - entry : entry - target) / risk,
      isLong, toBar: sessionBars - 1,
      stopRule: { kind: stopRuleKind, value: stopRuleValue },
    });

    const cur = inst ? inst.currency : "₹";
    const pct = (v) => `${(v * 100).toFixed(1)}%`;

    let mcHtml;
    if (!mc) {
      mcHtml = `<div class="strategy-empty">The session pool is empty, so there is nothing to resample. Try more sessions or fewer bars per session.</div>`;
    } else {
      mcHtml = `
        <div class="strategy-stats">
          <div class="strategy-stat">
            <span class="strategy-stat-label">Hits target</span>
            <span class="strategy-stat-value text-pos">${pct(mc.probabilityTarget)}</span>
            <div class="prob-bar is-target"><span style="width:${(mc.probabilityTarget * 100).toFixed(1)}%"></span></div>
          </div>
          <div class="strategy-stat">
            <span class="strategy-stat-label">Hits stop</span>
            <span class="strategy-stat-value text-neg">${pct(mc.probabilityStop)}</span>
            <div class="prob-bar is-stop"><span style="width:${(mc.probabilityStop * 100).toFixed(1)}%"></span></div>
          </div>
          <div class="strategy-stat">
            <span class="strategy-stat-label">Neither</span>
            <span class="strategy-stat-value">${pct(mc.probabilityNeither)}</span>
            <span class="strategy-stat-sub">still open at the close</span>
          </div>
          <div class="strategy-stat">
            <span class="strategy-stat-label">Green at the close</span>
            <span class="strategy-stat-value ${mc.probabilityGreen >= 0.5 ? "text-pos" : "text-neg"}">${pct(mc.probabilityGreen)}</span>
          </div>
          <div class="strategy-stat">
            <span class="strategy-stat-label">Average R</span>
            <span class="strategy-stat-value ${mc.averageR >= 0 ? "text-pos" : "text-neg"}">${mc.averageR >= 0 ? "+" : ""}${mc.averageR.toFixed(2)}R</span>
            <span class="strategy-stat-sub">target is ${mc.rAtTarget.toFixed(2)}R</span>
          </div>
          <div class="strategy-stat">
            <span class="strategy-stat-label">Close, median</span>
            <span class="strategy-stat-value mono">${fmtPrice(mc.medianClose, cur)}</span>
            <span class="strategy-stat-sub">5th ${fmtPrice(mc.p5Close, cur)} &middot; 95th ${fmtPrice(mc.p95Close, cur)}</span>
          </div>
        </div>
        <div class="strategy-hint" style="margin-top:12px;">
          ${mc.replays.toLocaleString("en-IN")} replays of the ${mc.barsLeft} bars left in the session, seeded at ${seed}
          &mdash; the same seed always replays the same session. Risk per unit ${fmtPrice(risk, cur)}.
        </div>`;
    }

    const replayRows = replay.trades.slice(-12).reverse().map((t) => `
      <tr>
        <td class="mono">#${t.sessionIndex + 1}</td>
        <td class="num mono">${t.entryBar}</td>
        <td class="num mono">${fmtPrice(t.entry, cur)}</td>
        <td class="num mono">${fmtPrice(t.stop, cur)}</td>
        <td class="num mono">${fmtPrice(t.target, cur)}</td>
        <td><span class="setup-chip ${t.outcome === "TARGET" ? "is-bull" : t.outcome === "STOP" ? "is-bear" : "is-warn"}">${t.outcome}</span></td>
        <td class="num mono ${t.r >= 0 ? "text-pos" : "text-neg"}">${t.r >= 0 ? "+" : ""}${t.r.toFixed(2)}R</td>
      </tr>`).join("");

    host.innerHTML = `
      <div class="strategy-card">
        <div class="strategy-card-head">
          <h3>Monte Carlo &mdash; ${esc(symbol)} ${isLong ? "long" : "short"} from ${fmtPrice(entry, cur)}</h3>
          <p>Stop ${fmtPrice(stop, cur)} &middot; target ${fmtPrice(target, cur)} &middot; entered on bar ${fromBar} of ${sessionBars}.</p>
        </div>
        ${mcHtml}
      </div>
      <div class="strategy-card">
        <div class="strategy-card-head">
          <h3>History replay &mdash; the opening-range rule, session by session</h3>
          <p>Enter on the first close ${isLong ? "above the opening-range high" : "below the opening-range low"}
            (first ${orBars} bar${orBars === 1 ? "" : "s"}), stop at the ${esc(document.getElementById("simStopRule").selectedOptions[0].textContent.toLowerCase())}, exit at ${((isLong ? target - entry : entry - target) / risk).toFixed(2)}R.</p>
        </div>
        <div class="strategy-stats">
          <div class="strategy-stat"><span class="strategy-stat-label">Sessions</span><span class="strategy-stat-value">${replay.sessions}</span><span class="strategy-stat-sub">${replay.triggered} triggered the rule</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Target</span><span class="strategy-stat-value text-pos">${replay.target}</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Stop</span><span class="strategy-stat-value text-neg">${replay.stop}</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Neither</span><span class="strategy-stat-value">${replay.neither}</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Win rate</span><span class="strategy-stat-value">${replay.winRate == null ? "&mdash;" : pct(replay.winRate)}</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Average R</span><span class="strategy-stat-value ${(replay.averageR || 0) >= 0 ? "text-pos" : "text-neg"}">${replay.averageR == null ? "&mdash;" : (replay.averageR >= 0 ? "+" : "") + replay.averageR.toFixed(2) + "R"}</span></div>
        </div>
        ${replay.triggered === 0
          ? `<div class="strategy-empty">The rule never triggered in these ${replay.sessions} session${replay.sessions === 1 ? "" : "s"}. ${stopRuleKind === "price" ? "A fixed-price stop rarely sits correctly across sessions — try the opening-range low or a percent." : ""}</div>`
          : `<div class="table-wrap"><table class="data-table">
              <thead><tr><th>Session</th><th class="num">Entry bar</th><th class="num">Entry</th><th class="num">Stop</th><th class="num">Target</th><th>Outcome</th><th class="num">R</th></tr></thead>
              <tbody>${replayRows}</tbody>
            </table></div>
            ${replay.triggered > 12 ? `<div class="strategy-hint" style="margin-top:8px;">Showing the last 12 of ${replay.triggered} triggered sessions.</div>` : ""}`}
      </div>`;
  }

  // -------------------------------------------------------------- tax lots

  function lotSymbols() {
    const fromLots = state.taxLots.map((l) => l.symbol);
    const fromHeld = Object.keys(deliveryHoldings());
    const all = Array.from(new Set(fromLots.concat(fromHeld)));
    if (all.length === 0) {
      return Array.from(market.values())
        .filter((i) => i.type === "EQUITY")
        .map((i) => i.symbol);
    }
    return all.sort();
  }

  function renderTaxLots() {
    const Strategy = window.PaperPulseStrategy;
    const sel = document.getElementById("lotSymbol");
    const symbols = lotSymbols();
    const keep = sel.value;
    sel.innerHTML = symbols.map((s) => `<option value="${esc(s)}">${esc(s)}</option>`).join("");
    sel.value = symbols.indexOf(keep) >= 0 ? keep : symbols[0];

    const symbol = sel.value;
    const inst = market.get(symbol);
    const price = inst ? inst.ltp : 0;
    const today = isoToday();

    if (!document.getElementById("lotAddDate").value) document.getElementById("lotAddDate").value = today;
    if (!document.getElementById("saleDate").value) document.getElementById("saleDate").value = today;
    if (!document.getElementById("salePrice").value && price) {
      document.getElementById("salePrice").value = price.toFixed(2);
    }
    if (!document.getElementById("lotAddCost").value && price) {
      document.getElementById("lotAddCost").value = price.toFixed(2);
    }

    const lots = state.taxLots.filter((l) => l.symbol === symbol);
    const body = document.getElementById("lotBody");

    if (lots.length === 0) {
      body.innerHTML = `<tr><td colspan="9" class="strategy-empty">
        No lots recorded for ${esc(symbol)}. Add one below, or import your open delivery positions.
      </td></tr>`;
    } else {
      const marked = Strategy.unrealisedLots(lots.map(toEngineLot), price, today);
      body.innerHTML = marked.map((u) => {
        const cost = u.lot.costPerShare * u.lot.shares;
        return `<tr>
          <td class="mono">${esc(u.lot.id)}</td>
          <td class="mono">${esc(u.lot.acquired)}</td>
          <td class="num mono">${u.lot.shares}</td>
          <td class="num mono">${fmtInr(u.lot.costPerShare)}</td>
          <td class="num mono">${fmtInr(cost)}</td>
          <td class="num mono">${fmtInr(u.marketValue)}</td>
          <td class="num mono ${u.gain >= 0 ? "text-pos" : "text-neg"}">${fmtInr(u.gain, true)}</td>
          <td><span class="setup-chip ${u.term === "LONG" ? "is-bull" : "is-warn"}">${u.term === "LONG" ? "Long term" : "Short term"}</span></td>
          <td class="num"><button class="icon-btn-x" data-lot-remove="${esc(u.lot.id)}" title="Remove this lot">&times;</button></td>
        </tr>`;
      }).join("");
    }

    document.getElementById("saleLotIdsWrap").style.display =
      document.getElementById("saleMethod").value === "SPECIFIC" ? "flex" : "none";

    renderHarvestCandidates();
  }

  function toEngineLot(l) {
    return { id: l.id, acquired: l.acquired, shares: l.shares, costPerShare: l.costPerShare };
  }

  function runSaleSimulation() {
    const Strategy = window.PaperPulseStrategy;
    const host = document.getElementById("saleResults");
    const symbol = document.getElementById("lotSymbol").value;
    const inst = market.get(symbol);
    const lots = state.taxLots.filter((l) => l.symbol === symbol).map(toEngineLot);
    const shares = Math.floor(Number(document.getElementById("saleShares").value) || 0);
    const price = Number(document.getElementById("salePrice").value) || 0;
    const soldOn = document.getElementById("saleDate").value || isoToday();
    const method = document.getElementById("saleMethod").value;
    const lotIds = document.getElementById("saleLotIds").value
      .split(",").map((s) => s.trim()).filter(Boolean);

    let res;
    try {
      res = Strategy.simulateSale({ lots, shares, price, soldOn, method, lotIds });
    } catch (e) {
      host.innerHTML = `<ul class="risk-reasons"><li>${esc(e.message || String(e))}</li></ul>`;
      return;
    }

    const rows = res.consumed.map((c) => `
      <tr>
        <td class="mono">${esc(c.lotId)}</td>
        <td class="mono">${esc(c.acquired)}</td>
        <td class="num mono">${c.shares}</td>
        <td class="num mono">${fmtInr(c.basis)}</td>
        <td class="num mono">${fmtInr(c.proceeds)}</td>
        <td class="num mono ${c.gain >= 0 ? "text-pos" : "text-neg"}">${fmtInr(c.gain, true)}</td>
        <td><span class="setup-chip ${c.term === "LONG" ? "is-bull" : "is-warn"}">${c.term === "LONG" ? "Long term" : "Short term"}</span></td>
      </tr>`).join("");

    host.innerHTML = `
      <div class="strategy-stats">
        <div class="strategy-stat"><span class="strategy-stat-label">Shares</span><span class="strategy-stat-value mono">${res.shares}</span><span class="strategy-stat-sub">${esc(symbol)} @ ${fmtPrice(price, inst ? inst.currency : "₹")}</span></div>
        <div class="strategy-stat"><span class="strategy-stat-label">Proceeds</span><span class="strategy-stat-value mono">${fmtInr(res.proceeds)}</span></div>
        <div class="strategy-stat"><span class="strategy-stat-label">Cost basis</span><span class="strategy-stat-value mono">${fmtInr(res.basis)}</span></div>
        <div class="strategy-stat"><span class="strategy-stat-label">Total gain</span><span class="strategy-stat-value mono ${res.gain >= 0 ? "text-pos" : "text-neg"}">${fmtInr(res.gain, true)}</span></div>
        <div class="strategy-stat"><span class="strategy-stat-label">Short term</span><span class="strategy-stat-value mono ${res.shortTermGain >= 0 ? "text-pos" : "text-neg"}">${fmtInr(res.shortTermGain, true)}</span><span class="strategy-stat-sub">held 12 months or less</span></div>
        <div class="strategy-stat"><span class="strategy-stat-label">Long term</span><span class="strategy-stat-value mono ${res.longTermGain >= 0 ? "text-pos" : "text-neg"}">${fmtInr(res.longTermGain, true)}</span><span class="strategy-stat-sub">held over 12 months</span></div>
      </div>
      <div class="strategy-hint" style="margin-top:12px;">
        The split by holding period is what does not change; the rates do, with every budget, so no rate is
        applied here. ${method === "FIFO" ? "FIFO is what your depository will actually apply." : "This is a planning view — the depository applies FIFO regardless."}
      </div>
      <div class="table-wrap" style="margin-top:4px;">
        <table class="data-table">
          <thead><tr><th>Lot</th><th>Acquired</th><th class="num">Shares</th><th class="num">Basis</th><th class="num">Proceeds</th><th class="num">Gain</th><th>Term</th></tr></thead>
          <tbody>${rows}</tbody>
        </table>
      </div>`;
  }

  function renderHarvestCandidates() {
    const Strategy = window.PaperPulseStrategy;
    const body = document.getElementById("harvestBody");
    const minLoss = Number(document.getElementById("harvestMinLoss").value) || 0;
    const today = isoToday();

    const bySymbol = {};
    state.taxLots.forEach((l) => {
      (bySymbol[l.symbol] = bySymbol[l.symbol] || []).push(l);
    });

    const rows = [];
    Object.keys(bySymbol).sort().forEach((symbol) => {
      const inst = market.get(symbol);
      if (!inst) return;
      Strategy.harvestCandidates(bySymbol[symbol].map(toEngineLot), inst.ltp, today, minLoss)
        .forEach((u) => rows.push({ symbol, u }));
    });

    rows.sort((a, b) => a.u.gain - b.u.gain);

    if (rows.length === 0) {
      body.innerHTML = `<tr><td colspan="8" class="strategy-empty">
        No lot is sitting on a loss of ${fmtInr(minLoss)} or more.
      </td></tr>`;
      return;
    }

    body.innerHTML = rows.map(({ symbol, u }) => `
      <tr>
        <td><strong>${esc(symbol)}</strong></td>
        <td class="mono">${esc(u.lot.id)}</td>
        <td class="mono">${esc(u.lot.acquired)}</td>
        <td class="num mono">${u.lot.shares}</td>
        <td class="num mono">${fmtInr(u.lot.costPerShare * u.lot.shares)}</td>
        <td class="num mono">${fmtInr(u.marketValue)}</td>
        <td class="num mono text-neg">${fmtInr(u.gain, true)}</td>
        <td><span class="setup-chip ${u.term === "LONG" ? "is-bull" : "is-warn"}">${u.term === "LONG" ? "Long term" : "Short term"}</span></td>
      </tr>`).join("");
  }

  function importDeliveryLots() {
    const held = state.positions.filter((p) => p.product === "CARRY_FORWARD" && p.side === "BUY" && p.qty > 0);
    if (held.length === 0) {
      showToast("No open delivery positions to import.", "warn");
      return;
    }
    let added = 0;
    held.forEach((p) => {
      const lotId = String(p.id);
      if (state.taxLots.some((l) => l.id === lotId)) return;
      const chargesPerShare = p.entryCharges && p.entryCharges.total ? p.entryCharges.total / p.qty : 0;
      state.taxLots.push({
        id: lotId,
        symbol: p.symbol,
        acquired: isoFromTs(p.openedAt),
        shares: p.qty,
        costPerShare: Number((p.avgEntry + chargesPerShare).toFixed(4)),
      });
      added++;
    });
    saveState();
    showToast(added > 0 ? `Imported ${added} lot${added === 1 ? "" : "s"} from open delivery positions.` : "Those positions are already in the lot book.", added > 0 ? "success" : "info");
    renderTaxLots();
  }

  // ------------------------------------------------------------- rebalancer

  function renderRebalanceTargets() {
    const body = document.getElementById("rebTargetBody");
    const cashField = document.getElementById("rebCash");
    if (!cashField.value) cashField.value = Math.max(0, freeMargin()).toFixed(0);

    const targets = state.rebalanceTargets;
    const keys = Object.keys(targets).sort();
    const options = Array.from(market.values())
      .filter((i) => i.type === "EQUITY")
      .map((i) => i.symbol);

    if (keys.length === 0) {
      body.innerHTML = `<tr><td colspan="3" class="strategy-empty">
        No target weights yet. &ldquo;Equal-weight what I hold&rdquo; fills them from your open delivery
        positions, or add them one at a time.
      </td></tr>`;
      return;
    }

    body.innerHTML = keys.map((sym) => `
      <tr class="strategy-row">
        <td>
          <select data-reb-symbol="${esc(sym)}">
            ${options.map((o) => `<option value="${esc(o)}"${o === sym ? " selected" : ""}>${esc(o)}</option>`).join("")}
          </select>
        </td>
        <td class="num"><input type="number" min="0" step="0.5" value="${targets[sym]}" data-reb-weight="${esc(sym)}" /></td>
        <td class="num"><button class="icon-btn-x" data-reb-remove="${esc(sym)}" title="Remove this target">&times;</button></td>
      </tr>`).join("");
  }

  function runRebalance() {
    const Strategy = window.PaperPulseStrategy;
    const host = document.getElementById("rebResults");
    const cash = Number(document.getElementById("rebCash").value) || 0;
    const bandPct = Number(document.getElementById("rebBand").value);
    const sellUntracked = document.getElementById("rebSellUntracked").checked;

    const held = deliveryHoldings();
    const holdings = Object.keys(held).map((s) => ({ symbol: s, shares: held[s] }));
    const targetWeights = Object.assign({}, state.rebalanceTargets);

    if (holdings.length === 0 && Object.keys(targetWeights).length === 0) {
      host.innerHTML = `<div class="strategy-card"><div class="strategy-empty">
        Nothing to rebalance: no open delivery positions and no target weights.
      </div></div>`;
      return;
    }

    const prices = {};
    Array.from(new Set(Object.keys(held).concat(Object.keys(targetWeights)))).forEach((s) => {
      const inst = market.get(s);
      if (inst) prices[s] = inst.ltp;
    });

    let plan;
    try {
      plan = Strategy.rebalance({
        holdings, prices, targetWeights,
        rules: Object.assign({}, state.traderRules, { budget: state.capital }),
        cash, bandPct: isNaN(bandPct) ? 5 : bandPct, sellUntracked,
      });
    } catch (e) {
      host.innerHTML = `<div class="strategy-card"><ul class="risk-reasons"><li>${esc(e.message || String(e))}</li></ul></div>`;
      return;
    }

    const driftRows = plan.rows.map((r) => `
      <tr>
        <td><strong>${esc(r.symbol)}</strong>${r.tracked ? "" : `<span class="strategy-stat-sub">no target</span>`}</td>
        <td class="num mono">${r.shares}</td>
        <td class="num mono">${fmtInr(r.price)}</td>
        <td class="num mono">${fmtInr(r.value)}</td>
        <td class="num mono">${r.currentPct.toFixed(2)}%</td>
        <td class="num mono">${r.targetPct.toFixed(2)}%</td>
        <td class="num mono ${Math.abs(r.drift) > (isNaN(bandPct) ? 5 : bandPct) ? (r.drift > 0 ? "text-neg" : "text-pos") : ""}">${r.drift >= 0 ? "+" : ""}${r.drift.toFixed(2)}</td>
        <td><span class="setup-chip ${r.action === "hold" ? "" : r.action.indexOf("sell") === 0 ? "is-bear" : "is-bull"}">${esc(r.action)}</span></td>
      </tr>`).join("");

    const tradeRows = plan.trades.map((t) => `
      <tr>
        <td><strong>${esc(t.symbol)}</strong></td>
        <td><span class="setup-chip ${t.isBuy ? "is-bull" : "is-bear"}">${t.isBuy ? "BUY" : "SELL"}</span></td>
        <td class="num mono">${t.quantity}</td>
        <td class="num mono">${fmtInr(t.price)}</td>
        <td class="num mono">${fmtInr(t.value)}</td>
        <td>${esc(t.why)}</td>
        <td class="num"><button class="btn btn-ghost btn-sm" data-reb-ticket="${esc(t.symbol)}" data-reb-side="${t.isBuy ? "BUY" : "SELL"}" data-reb-qty="${t.quantity}">Ticket</button></td>
      </tr>`).join("");

    host.innerHTML = `
      <div class="strategy-card">
        <div class="strategy-card-head"><h3>Drift</h3></div>
        <div class="strategy-stats">
          <div class="strategy-stat"><span class="strategy-stat-label">Portfolio value</span><span class="strategy-stat-value mono">${fmtInr(plan.totalValue)}</span><span class="strategy-stat-sub">holdings + cash</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Cash</span><span class="strategy-stat-value mono">${fmtInr(plan.cash)}</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Cash buffer held back</span><span class="strategy-stat-value mono">${fmtInr(plan.cashBuffer)}</span><span class="strategy-stat-sub">${state.traderRules.cashBufferPct}% of the book</span></div>
          <div class="strategy-stat"><span class="strategy-stat-label">Trades proposed</span><span class="strategy-stat-value">${plan.trades.length}</span></div>
        </div>
        <div class="table-wrap" style="margin-top:12px;">
          <table class="data-table">
            <thead><tr><th>Symbol</th><th class="num">Shares</th><th class="num">Price</th><th class="num">Value</th><th class="num">Now</th><th class="num">Target</th><th class="num">Drift</th><th>Action</th></tr></thead>
            <tbody>${driftRows}</tbody>
          </table>
        </div>
        ${plan.notes.length ? `<ul class="strategy-notes">${plan.notes.map((n) => `<li>${esc(n)}</li>`).join("")}</ul>` : ""}
      </div>
      <div class="strategy-card">
        <div class="strategy-card-head">
          <h3>Proposed trades</h3>
          <p>Sells are listed first because their proceeds fund the buys in the same pass.</p>
        </div>
        ${plan.trades.length === 0
          ? `<div class="strategy-empty">Every holding is inside the ${isNaN(bandPct) ? 5 : bandPct}-point band. Nothing worth the brokerage.</div>`
          : `<div class="table-wrap"><table class="data-table">
              <thead><tr><th>Symbol</th><th>Side</th><th class="num">Qty</th><th class="num">Price</th><th class="num">Value</th><th>Why</th><th class="num">Place</th></tr></thead>
              <tbody>${tradeRows}</tbody>
            </table></div>`}
      </div>`;
  }

  // --------------------------------------------------------------- screener

  function screenerCompanies() {
    const Strategy = window.PaperPulseStrategy;
    return screenableInstruments("ALL").map((inst) => {
      const closes = dailyCloses(inst.symbol);
      const daily = Strategy.findDailySetups(closes);
      const metrics = {
        ltp: Number(inst.ltp.toFixed(2)),
        changePct: inst.prevClose > 0 ? Number(((inst.ltp / inst.prevClose - 1) * 100).toFixed(2)) : null,
        segment: inst.segment,
      };
      if (daily) {
        metrics.rsi14 = daily.rsi == null ? null : Number(daily.rsi.toFixed(2));
        metrics.vsHigh20Pct = Number(((inst.ltp / daily.high20 - 1) * 100).toFixed(2));
        metrics.vsMa20Pct = Number(((inst.ltp / daily.ma20 - 1) * 100).toFixed(2));
        metrics.range5Pct = Number(daily.range5Pct.toFixed(2));
        metrics.runPct = Number(daily.runPct.toFixed(2));
      }
      return { ticker: inst.symbol, name: inst.name, metrics };
    });
  }

  function renderScreenerRules() {
    const body = document.getElementById("screenRuleBody");
    const rankSel = document.getElementById("screenRankBy");
    if (rankSel.options.length === 0) {
      rankSel.innerHTML = `<option value="">nothing (keep rule order)</option>` +
        SCREEN_METRICS.filter((m) => m.numeric)
          .map((m) => `<option value="${esc(m.key)}">${esc(m.label)}</option>`).join("");
    }

    if (state.screenRules.length === 0) {
      body.innerHTML = `<tr><td colspan="4" class="strategy-empty">No rules. Every instrument passes a screen with no rules — add one.</td></tr>`;
      return;
    }

    body.innerHTML = state.screenRules.map((rule, i) => {
      const metric = SCREEN_METRICS.find((m) => m.key === rule.metric);
      const valueCell = rule.op === "between"
        ? `<input type="number" step="0.01" value="${Array.isArray(rule.value) ? rule.value[0] : 0}" data-screen-lo="${i}" style="width:84px" />
           <span class="text-muted">to</span>
           <input type="number" step="0.01" value="${Array.isArray(rule.value) ? rule.value[1] : 0}" data-screen-hi="${i}" style="width:84px" />`
        : rule.op === "in" || rule.op === "not in"
          ? `<input type="text" value="${esc(Array.isArray(rule.value) ? rule.value.join(", ") : String(rule.value))}" data-screen-list="${i}" placeholder="NSE, BSE" />`
          : `<input type="${metric && !metric.numeric ? "text" : "number"}" step="0.01" value="${esc(String(rule.value))}" data-screen-val="${i}" />`;

      return `<tr class="strategy-row">
        <td><select data-screen-metric="${i}">
          ${SCREEN_METRICS.map((m) => `<option value="${esc(m.key)}"${m.key === rule.metric ? " selected" : ""}>${esc(m.label)}</option>`).join("")}
        </select></td>
        <td><select data-screen-op="${i}">
          ${window.PaperPulseStrategy.SCREEN_OPS.map((o) => `<option value="${esc(o)}"${o === rule.op ? " selected" : ""}>${esc(o)}</option>`).join("")}
        </select></td>
        <td>${valueCell}</td>
        <td class="num"><button class="icon-btn-x" data-screen-remove="${i}" title="Remove this rule">&times;</button></td>
      </tr>`;
    }).join("");
  }

  function runScreen() {
    const Strategy = window.PaperPulseStrategy;
    const host = document.getElementById("screenResults");
    const missing = document.getElementById("screenMissing").value;
    const rankBy = document.getElementById("screenRankBy").value;
    const onlyPassing = document.getElementById("screenOnlyPassing").checked;

    const companies = screenerCompanies();
    const results = Strategy.screen(companies, state.screenRules, missing, rankBy ? [rankBy] : []);
    const shown = onlyPassing ? results.filter((r) => r.passed) : results;

    document.getElementById("screenerCount").textContent = String(results.filter((r) => r.passed).length);

    if (shown.length === 0) {
      host.innerHTML = `<div class="strategy-card"><div class="strategy-empty">
        Nothing passed all ${state.screenRules.length} rule${state.screenRules.length === 1 ? "" : "s"}.
        Untick &ldquo;only passing rows&rdquo; to see why each one failed.
      </div></div>`;
      return;
    }

    const rows = shown.map((r) => {
      const inst = market.get(r.ticker);
      return `<tr>
        <td><strong>${esc(r.ticker)}</strong><span class="strategy-stat-sub">${esc(r.name || "")}</span></td>
        <td class="num mono">${inst ? fmtPrice(inst.ltp, inst.currency) : "&mdash;"}</td>
        <td><span class="setup-chip ${r.passed ? "is-bull" : "is-bear"}">${r.passed ? "PASS" : "FAIL"}</span></td>
        <td class="num mono">${r.score == null ? "&mdash;" : r.score.toFixed(2)}</td>
        <td>${r.checks.map((c) => `<div class="rule-reason ${c.passed === true ? "is-pass" : c.passed === false ? "is-fail" : "is-skip"}">${c.passed === true ? "✓" : c.passed === false ? "✗" : "–"} ${esc(c.reason)}</div>`).join("")}</td>
      </tr>`;
    }).join("");

    host.innerHTML = `
      <div class="strategy-card">
        <div class="strategy-card-head">
          <h3>${results.filter((r) => r.passed).length} of ${results.length} instruments pass</h3>
          <p>Passing rows come first, then by ${rankBy ? esc(rankBy) : "fewest failures"}, then alphabetically, so the order is stable between runs.</p>
        </div>
        <div class="table-wrap">
          <table class="data-table">
            <thead><tr><th>Symbol</th><th class="num">LTP</th><th>Verdict</th><th class="num">Score</th><th>Every rule, and by how much</th></tr></thead>
            <tbody>${rows}</tbody>
          </table>
        </div>
      </div>`;
  }

  // ------------------------------------------------- workbench state changes

  function addTaxLot() {
    const symbol = document.getElementById("lotSymbol").value;
    const acquired = document.getElementById("lotAddDate").value;
    const shares = Math.floor(Number(document.getElementById("lotAddShares").value) || 0);
    const costPerShare = Number(document.getElementById("lotAddCost").value);

    if (!symbol) { showToast("Pick a symbol first.", "warn"); return; }
    if (!/^\d{4}-\d{2}-\d{2}$/.test(acquired)) { showToast("Give the lot an acquisition date.", "warn"); return; }
    if (!(shares > 0)) { showToast("A lot needs a positive number of shares.", "warn"); return; }
    if (!(costPerShare > 0)) { showToast("A lot needs a positive cost per share.", "warn"); return; }

    const n = state.taxLots.filter((l) => l.symbol === symbol).length + 1;
    let id = `L${n}`;
    while (state.taxLots.some((l) => l.symbol === symbol && l.id === id)) id = `L${id.slice(1)}b`;

    state.taxLots.push({ id, symbol, acquired, shares, costPerShare });
    saveState();
    renderTaxLots();
    showToast(`Lot ${id}: ${shares} ${symbol} at ${fmtInr(costPerShare)} a share.`, "success");
  }

  function equalWeightHeld() {
    const held = deliveryHoldings();
    const symbols = Object.keys(held);
    if (symbols.length === 0) {
      showToast("No open delivery positions to weight.", "warn");
      return;
    }
    const w = Number((100 / symbols.length).toFixed(2));
    state.rebalanceTargets = {};
    symbols.forEach((s) => { state.rebalanceTargets[s] = w; });
    saveState();
    renderRebalanceTargets();
  }

  function addRebalanceTarget() {
    const taken = Object.keys(state.rebalanceTargets);
    const candidate = Array.from(market.values())
      .filter((i) => i.type === "EQUITY" && taken.indexOf(i.symbol) < 0)[0];
    if (!candidate) { showToast("Every equity already has a target.", "warn"); return; }
    state.rebalanceTargets[candidate.symbol] = 10;
    saveState();
    renderRebalanceTargets();
  }

  function addScreenRule() {
    state.screenRules.push({ metric: "ltp", op: ">", value: 0 });
    saveState();
    renderScreenerRules();
  }

  function resetScreenRules() {
    state.screenRules = DEFAULT_SCREEN_RULES.map((r) => Object.assign({}, r, {
      value: Array.isArray(r.value) ? r.value.slice() : r.value,
    }));
    saveState();
    renderScreenerRules();
    document.getElementById("screenResults").innerHTML = "";
  }

  // The value field's type depends on the operator, so switching operator has
  // to recast the stored value rather than leave a number where a list belongs.
  function setScreenRuleOp(index, op) {
    const rule = state.screenRules[index];
    if (!rule) return;
    const wasList = rule.op === "in" || rule.op === "not in";
    const wasRange = rule.op === "between";
    const isList = op === "in" || op === "not in";
    const isRange = op === "between";
    if (isRange && !wasRange) {
      const n = Number(wasList ? 0 : rule.value) || 0;
      rule.value = [n, n + 10];
    } else if (isList && !wasList) {
      rule.value = [String(wasRange ? "" : rule.value)].filter(Boolean);
    } else if (!isList && !isRange && (wasList || wasRange)) {
      rule.value = 0;
    }
    rule.op = op;
    saveState();
    renderScreenerRules();
  }

  function bindStrategyWorkbench() {
    // --- subtabs
    const panes = [
      ["scanner", "strategyScannerPane"],
      ["trailing", "strategyTrailingPane"],
      ["simulator", "strategySimulatorPane"],
      ["taxlots", "strategyTaxLotsPane"],
      ["rebalance", "strategyRebalancePane"],
      ["screener", "strategyScreenerPane"],
    ];
    document.querySelectorAll("#strategySubTabs .subtab-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentStrategySubTab = btn.dataset.ssub;
        document.querySelectorAll("#strategySubTabs .subtab-btn")
          .forEach((b) => b.classList.toggle("active", b === btn));
        panes.forEach(([key, id]) => {
          document.getElementById(id).style.display = currentStrategySubTab === key ? "block" : "none";
        });
        renderStrategy();
      });
    });

    // --- dynamic trailing ATR calculator
    const trailPosSel = document.getElementById("trailPositionSelect");
    if (trailPosSel) trailPosSel.addEventListener("change", syncTrailingInputsFromSelection);
    const trailSymSel = document.getElementById("trailSymbolSelect");
    if (trailSymSel) {
      trailSymSel.addEventListener("change", () => {
        if (trailPosSel) trailPosSel.value = "";
        syncTrailingInputsFromSelection();
      });
    }
    ["trailTimeframe", "trailAtrPeriod"].forEach((id) => {
      const el = document.getElementById(id);
      if (el) el.addEventListener("change", syncTrailingInputsFromSelection);
    });
    const trailProf = document.getElementById("trailProfile");
    if (trailProf) {
      trailProf.addEventListener("change", () => {
        const profiles = window.PaperPulseStrategy && window.PaperPulseStrategy.TRAILING_PROFILES;
        const p = profiles && profiles[trailProf.value];
        if (p) {
          document.getElementById("trailSlMult").value = String(p.slAtrMult);
          document.getElementById("trailTslStepMult").value = String(p.tslStepAtrMult);
          document.getElementById("trailTargetMult").value = String(p.targetAtrMult);
          document.getElementById("trailTargetStepMult").value = String(p.targetStepAtrMult);
          document.getElementById("trailBeMult").value = String(p.activationAtrMult);
        }
        runWebTrailingAtrCalc();
      });
    }
    ["trailSide", "trailAutoAdapt"].forEach((id) => {
      const el = document.getElementById(id);
      if (el) el.addEventListener("change", runWebTrailingAtrCalc);
    });
    const trailCalcBtn = document.getElementById("trailCalcBtn");
    if (trailCalcBtn) trailCalcBtn.addEventListener("click", runWebTrailingAtrCalc);
    const trailSyncBtn = document.getElementById("trailSyncAtrBtn");
    if (trailSyncBtn) trailSyncBtn.addEventListener("click", syncTrailingInputsFromSelection);
    const trailApplyBtn = document.getElementById("trailApplyPosBtn");
    if (trailApplyBtn) {
      trailApplyBtn.addEventListener("click", () => {
        const posId = document.getElementById("trailPositionSelect")?.value || "";
        const pos = state.positions.find((p) => p.id === posId);
        if (!pos || !lastWebTrailingPlan) {
          showToast("Select an active position and compute a trailing plan first.", "warn");
          return;
        }
        pos.stopLoss = lastWebTrailingPlan.dynamicTrailingStopLoss;
        pos.target = lastWebTrailingPlan.optimalTargetPrice;
        pos.trailingSlStep = lastWebTrailingPlan.optimalTslStepDistance;
        pos.trailingTargetStep = lastWebTrailingPlan.optimalTargetStepDistance;
        saveState();
        renderPositions();
        showToast(
          `Applied ATR Trailing SL (${pos.stopLoss.toFixed(2)}, step ${pos.trailingSlStep.toFixed(2)}) & Target (${pos.target.toFixed(2)}) to ${pos.symbol}`,
          "success"
        );
      });
    }

    // --- scanner
    document.querySelectorAll("#scannerSegFilter .pill").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentScannerSegment = btn.dataset.sseg;
        document.querySelectorAll("#scannerSegFilter .pill")
          .forEach((b) => b.classList.toggle("active", b === btn));
        renderScanner();
      });
    });
    ["scannerRunBtn"].forEach((id) =>
      document.getElementById(id).addEventListener("click", renderScanner));
    ["scannerOnlySetups", "scannerOrBars", "scannerVolX"].forEach((id) =>
      document.getElementById(id).addEventListener("change", renderScanner));
    document.getElementById("scannerBody").addEventListener("click", (e) => {
      const btn = e.target.closest("[data-scan-trade]");
      if (btn) openOrderModal(btn.dataset.scanTrade, "BUY");
    });

    // --- simulator
    document.getElementById("simRunBtn").addEventListener("click", runSimulation);
    document.getElementById("simFromLtpBtn").addEventListener("click", fillSimulatorFromMarket);
    document.getElementById("simRegenBtn").addEventListener("click", () => {
      const symbol = document.getElementById("simSymbol").value;
      const sessionBars = Math.max(10, Number(document.getElementById("simSessionBars").value) || 75);
      simSeries(symbol, sessionBars, true);
      updateSimSourceNote();
      showToast("Session history regenerated — rerun the simulation to use it.", "info");
    });
    document.getElementById("simSymbol").addEventListener("change", () => {
      fillSimulatorFromMarket();
      updateSimSourceNote();
    });
    document.getElementById("simDirection").addEventListener("change", fillSimulatorFromMarket);
    document.getElementById("simSessionBars").addEventListener("change", updateSimSourceNote);

    // --- tax lots
    document.getElementById("lotSymbol").addEventListener("change", () => {
      document.getElementById("salePrice").value = "";
      document.getElementById("lotAddCost").value = "";
      document.getElementById("saleResults").innerHTML = "";
      renderTaxLots();
    });
    document.getElementById("lotImportBtn").addEventListener("click", importDeliveryLots);
    document.getElementById("lotClearBtn").addEventListener("click", () => {
      const symbol = document.getElementById("lotSymbol").value;
      const before = state.taxLots.length;
      state.taxLots = state.taxLots.filter((l) => l.symbol !== symbol);
      saveState();
      document.getElementById("saleResults").innerHTML = "";
      renderTaxLots();
      showToast(`Removed ${before - state.taxLots.length} lot(s) for ${symbol}.`, "info");
    });
    document.getElementById("lotAddBtn").addEventListener("click", addTaxLot);
    document.getElementById("lotBody").addEventListener("click", (e) => {
      const btn = e.target.closest("[data-lot-remove]");
      if (!btn) return;
      const symbol = document.getElementById("lotSymbol").value;
      state.taxLots = state.taxLots.filter(
        (l) => !(l.symbol === symbol && l.id === btn.dataset.lotRemove)
      );
      saveState();
      document.getElementById("saleResults").innerHTML = "";
      renderTaxLots();
    });
    document.getElementById("saleMethod").addEventListener("change", () => {
      document.getElementById("saleLotIdsWrap").style.display =
        document.getElementById("saleMethod").value === "SPECIFIC" ? "flex" : "none";
    });
    document.getElementById("saleRunBtn").addEventListener("click", runSaleSimulation);
    document.getElementById("harvestMinLoss").addEventListener("change", renderHarvestCandidates);

    // --- rebalancer
    document.getElementById("rebEqualBtn").addEventListener("click", equalWeightHeld);
    document.getElementById("rebAddRowBtn").addEventListener("click", addRebalanceTarget);
    document.getElementById("rebRunBtn").addEventListener("click", runRebalance);
    document.getElementById("rebTargetBody").addEventListener("change", (e) => {
      const weight = e.target.closest("[data-reb-weight]");
      if (weight) {
        const v = Number(weight.value);
        state.rebalanceTargets[weight.dataset.rebWeight] = v > 0 ? v : 0;
        saveState();
        return;
      }
      const swap = e.target.closest("[data-reb-symbol]");
      if (swap) {
        const from = swap.dataset.rebSymbol;
        const to = swap.value;
        if (to === from) return;
        if (state.rebalanceTargets[to] != null) {
          showToast(`${to} already has a target.`, "warn");
          renderRebalanceTargets();
          return;
        }
        state.rebalanceTargets[to] = state.rebalanceTargets[from];
        delete state.rebalanceTargets[from];
        saveState();
        renderRebalanceTargets();
      }
    });
    document.getElementById("rebTargetBody").addEventListener("click", (e) => {
      const btn = e.target.closest("[data-reb-remove]");
      if (!btn) return;
      delete state.rebalanceTargets[btn.dataset.rebRemove];
      saveState();
      renderRebalanceTargets();
    });
    document.getElementById("rebResults").addEventListener("click", (e) => {
      const btn = e.target.closest("[data-reb-ticket]");
      if (!btn) return;
      const inst = market.get(btn.dataset.rebTicket);
      if (!inst) return;
      openOrderModal(btn.dataset.rebTicket, btn.dataset.rebSide, {
        product: "CARRY_FORWARD",
        lots: Math.max(1, Math.round(Number(btn.dataset.rebQty) / inst.lotSize)),
      });
    });

    // --- screener
    document.getElementById("screenAddRuleBtn").addEventListener("click", addScreenRule);
    document.getElementById("screenResetBtn").addEventListener("click", resetScreenRules);
    document.getElementById("screenRunBtn").addEventListener("click", runScreen);
    document.getElementById("screenRuleBody").addEventListener("change", (e) => {
      const t = e.target;
      const metric = t.closest("[data-screen-metric]");
      if (metric) {
        state.screenRules[+metric.dataset.screenMetric].metric = metric.value;
        saveState();
        renderScreenerRules();
        return;
      }
      const op = t.closest("[data-screen-op]");
      if (op) { setScreenRuleOp(+op.dataset.screenOp, op.value); return; }

      const val = t.closest("[data-screen-val]");
      if (val) {
        const rule = state.screenRules[+val.dataset.screenVal];
        rule.value = val.type === "number" ? Number(val.value) : val.value;
        saveState();
        return;
      }
      const lo = t.closest("[data-screen-lo]");
      if (lo) {
        const rule = state.screenRules[+lo.dataset.screenLo];
        rule.value = [Number(lo.value), Array.isArray(rule.value) ? rule.value[1] : 0];
        saveState();
        return;
      }
      const hi = t.closest("[data-screen-hi]");
      if (hi) {
        const rule = state.screenRules[+hi.dataset.screenHi];
        rule.value = [Array.isArray(rule.value) ? rule.value[0] : 0, Number(hi.value)];
        saveState();
        return;
      }
      const list = t.closest("[data-screen-list]");
      if (list) {
        state.screenRules[+list.dataset.screenList].value =
          list.value.split(",").map((s) => s.trim()).filter(Boolean);
        saveState();
      }
    });
    document.getElementById("screenRuleBody").addEventListener("click", (e) => {
      const btn = e.target.closest("[data-screen-remove]");
      if (!btn) return;
      state.screenRules.splice(+btn.dataset.screenRemove, 1);
      saveState();
      renderScreenerRules();
    });
  }

  // =========================================================================
  // 14. BOOTSTRAP & TIMERS
  // =========================================================================
  function updateClockAndSession() {
    const p = getIstParts(new Date());
    const hh = String(p.hours).padStart(2, "0");
    const mm = String(p.minutes).padStart(2, "0");
    const ss = String(p.seconds).padStart(2, "0");
    document.getElementById("istClock").textContent = `${hh}:${mm}:${ss} IST`;

    const isWeekday = p.day >= 1 && p.day <= 5;
    const eqOpen = isWeekday && p.totalMinutes >= 555 && p.totalMinutes < 915;   // 09:15 - 15:15
    const optOpen = isWeekday && p.totalMinutes >= 555 && p.totalMinutes < 940;  // 09:15 - 15:40
    const label = eqOpen
      ? "NSE Open • Eq 15:15 | Opt 15:40"
      : optOpen
        ? "Eq Closed (15:15) • Opt Open till 15:40"
        : "India Closed • 15:15 Eq | 15:40 Opt";
    document.getElementById("sessionStatusLabel").textContent = label;
  }

  function applyTheme(theme) {
    const resolved = theme === "light" ? "light" : "dark";
    document.documentElement.setAttribute("data-theme", resolved);
    const btn = document.getElementById("toggleThemeBtn");
    if (btn) btn.textContent = resolved === "dark" ? "\u2600\ufe0f" : "\ud83c\udf19";
    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute("content", resolved === "light" ? "#f1f5f9" : "#0b1120");
  }

  function init() {
    applyTheme(state.theme);

    checkOAuthCallbackParams();
    bindEvents();
    updateClockAndSession();

    // Generate initial signals & render immediately
    scanSignals(false);
    renderAllViews();

    // Launch real live data feeds immediately!
    startBinanceWebSocket();
    pollBinanceRest();
    pollPublicIndiaAndMcxQuotes(false);
    loadRealCandlesForChart(currentChartSymbol, currentTf);
    loadIndicesStopChart("NIFTY", true);

    // Periodic live polling & evaluation timers
    setInterval(pollBinanceRest, 3500);
    setInterval(() => pollPublicIndiaAndMcxQuotes(false), 15000);
    pollAngelQuotes();
    setInterval(pollAngelQuotes, 5000);
    setInterval(() => {
      if (currentTab === "chart") loadIndicesStopChart(iscState.selectedIndex, true);
    }, 30000);

    setInterval(() => {
      updateClockAndSession();
      runFallbackSimTicks();
      evaluatePendingOrdersAndRisk();
      evaluateSignalOutcomes();
      renderTopMetrics();
      if (currentTab === "watchlist") renderWatchlist();
      else if (currentTab === "positions") renderPositions();
      else if (currentTab === "chart") {
        drawChart();
        tickIndicesStopChartLive();
      }
      else if (currentTab === "signals") renderSignals();
      syncOpenOptionChainWithLiveSpot();
    }, 1200);

    setInterval(() => {
      scanSignals(true);
      if (currentTab === "signals") renderSignals();
    }, 25000);

    // Zone and MTFA signals: history is cached per timeframe, so a pass after the first is cheap.
    setTimeout(scanZoneSignals, 8000);
    setInterval(scanZoneSignals, 60000);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})();
