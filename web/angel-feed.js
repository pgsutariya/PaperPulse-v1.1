/*
 * Angel One SmartAPI for the web app: login, symbol tokens, history and quotes for NSE and BSE.
 *
 * SmartAPI answers browsers directly (it sends CORS headers for this site), so Indian market
 * data does not depend on public CORS relays. The browser talks to Angel One with the user's own
 * API key and session; nothing goes through a third party.
 *
 * What is stored: the API key and client code (to pre-fill the form) and the session tokens
 * Angel One issues, which expire at midnight IST. The PIN and the 6-digit TOTP are sent once to
 * log in and never saved.
 *
 * Rate limits (smartapi.angelbroking.com/docs/RateLimit): candles 2/s and 40/min, search 1/s,
 * quotes 1/s. Every call waits its turn on a gate, so a busy page cannot trip a 403.
 */
(function (root) {
  "use strict";

  const API = "https://apiconnect.angelone.in";
  const STORE = "paperpulse_angel_session_v1";
  const TOKENS = "paperpulse_angel_tokens_v1";
  const IST_MS = 330 * 60000;

  /** Index tokens are fixed and not always returned by search. */
  const KNOWN = {
    "NSE:NIFTY50": "99926000",
    "NSE:BANKNIFTY": "99926009",
    "BSE:SENSEX": "99919000"
  };

  /** Sliding-window gate: at most perSecond calls a second and perMinute a minute. */
  function gate(perSecond, perMinute) {
    const stamps = [];
    let chain = Promise.resolve();
    async function wait() {
      for (;;) {
        const now = Date.now();
        while (stamps.length && now - stamps[0] > 60500) stamps.shift();
        const lastSecond = stamps.filter((t) => now - t < 1100).length;
        if (lastSecond < perSecond && (!perMinute || stamps.length < perMinute)) {
          stamps.push(now);
          return;
        }
        const oldestSecond = stamps.find((t) => now - t < 1100);
        const until = lastSecond >= perSecond ? oldestSecond + 1100 : stamps[0] + 60500;
        await new Promise((r) => setTimeout(r, Math.max(50, until - now)));
      }
    }
    return () => (chain = chain.then(wait, wait));
  }
  // Below SmartAPI's candle limit (2/s, 40/min) on purpose: the phone app may be using the same
  // account at the same time, and the limit is per account.
  const candleGate = gate(1, 30);
  const searchGate = gate(1);
  const quoteGate = gate(1);

  let session = load();
  const listeners = new Set();

  function load() {
    try {
      const s = JSON.parse(localStorage.getItem(STORE) || "null");
      return s && s.jwt && s.expiresAt > Date.now() ? s : (s ? { apiKey: s.apiKey, clientCode: s.clientCode } : null);
    } catch (_) {
      return null;
    }
  }

  function save() {
    try {
      if (session) localStorage.setItem(STORE, JSON.stringify(session));
      else localStorage.removeItem(STORE);
    } catch (_) {}
    listeners.forEach((fn) => { try { fn(status()); } catch (_) {} });
  }

  /** Next midnight IST, when Angel One sessions end. */
  function nextIstMidnight(now = Date.now()) {
    const day = Math.floor((now + IST_MS) / 86400000) + 1;
    return day * 86400000 - IST_MS;
  }

  function connected() {
    return Boolean(session && session.jwt && session.expiresAt > Date.now());
  }

  function status() {
    return {
      connected: connected(),
      apiKey: session ? session.apiKey || "" : "",
      clientCode: session ? session.clientCode || "" : "",
      expiresAt: connected() ? session.expiresAt : null,
      lastError: session ? session.lastError || null : null
    };
  }

  function headers(apiKey, jwt) {
    const h = {
      "Content-Type": "application/json",
      Accept: "application/json",
      "X-UserType": "USER",
      "X-SourceID": "WEB",
      "X-ClientLocalIP": "127.0.0.1",
      "X-ClientPublicIP": "127.0.0.1",
      "X-MACAddress": "02:00:00:00:00:00",
      "X-PrivateKey": apiKey
    };
    if (jwt) h.Authorization = `Bearer ${jwt}`;
    return h;
  }

  const stripBearer = (t) => String(t || "").replace(/^Bearer\s+/i, "").trim();

  /** RFC 6238 TOTP (SHA-1, 30 s, 6 digits) from a base32 secret, computed in the page. */
  async function totpFromSecret(secret, now = Date.now()) {
    const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    const clean = String(secret).replace(/[\s=-]/g, "").toUpperCase();
    let bits = "";
    for (const ch of clean) {
      const v = alphabet.indexOf(ch);
      if (v < 0) throw new Error("That is not a valid TOTP secret.");
      bits += v.toString(2).padStart(5, "0");
    }
    const key = new Uint8Array(bits.match(/.{8}/g).map((b) => parseInt(b, 2)));
    const counter = new Uint8Array(8);
    let c = Math.floor(now / 30000);
    for (let i = 7; i >= 0; i--) { counter[i] = c & 0xff; c = Math.floor(c / 256); }
    const k = await crypto.subtle.importKey("raw", key, { name: "HMAC", hash: "SHA-1" }, false, ["sign"]);
    const h = new Uint8Array(await crypto.subtle.sign("HMAC", k, counter));
    const o = h[h.length - 1] & 0xf;
    const code = (((h[o] & 0x7f) << 24) | (h[o + 1] << 16) | (h[o + 2] << 8) | h[o + 3]) % 1000000;
    return String(code).padStart(6, "0");
  }

  async function login({ apiKey, clientCode, pin, totp }) {
    apiKey = String(apiKey || "").trim();
    clientCode = String(clientCode || "").trim().toUpperCase();
    let code = String(totp || "").trim();
    if (!apiKey || !clientCode || !pin || !code) {
      throw new Error("Enter the API key, client code, PIN and the 6-digit TOTP code (or your TOTP secret).");
    }
    // A TOTP secret is turned into the current code here and not kept.
    if (!/^\d{6}$/.test(code)) {
      if (code.replace(/[\s=-]/g, "").length < 16) throw new Error("The TOTP code is 6 digits; a TOTP secret is 16 or more letters and digits.");
      code = await totpFromSecret(code);
    }
    totp = code;
    const res = await fetch(`${API}/rest/auth/angelbroking/user/v1/loginByPassword`, {
      method: "POST",
      headers: headers(apiKey),
      body: JSON.stringify({ clientcode: clientCode, password: String(pin), totp: String(totp).trim() })
    });
    const body = await res.json().catch(() => null);
    if (!res.ok || !body || !body.status || !body.data) {
      const msg = body ? `${body.message || "Login failed"}${body.errorcode ? ` (${body.errorcode})` : ""}` : `Login failed (HTTP ${res.status})`;
      throw new Error(msg);
    }
    const jwt = stripBearer(body.data.jwtToken);
    if (!jwt) throw new Error("Angel One accepted the login but sent no session token. Try again.");
    session = {
      apiKey,
      clientCode,
      jwt,
      feedToken: body.data.feedToken || "",
      refreshToken: body.data.refreshToken || "",
      expiresAt: nextIstMidnight(),
      lastError: null
    };
    save();
    return status();
  }

  /** Session from SmartAPI's publisher login redirect (?auth_token=…&feed_token=…). */
  function fromPublisherRedirect(apiKey, params) {
    const jwt = stripBearer(params.get("auth_token"));
    if (!apiKey || !jwt) return false;
    session = {
      apiKey: String(apiKey).trim(),
      clientCode: session ? session.clientCode || "" : "",
      jwt,
      feedToken: params.get("feed_token") || "",
      refreshToken: params.get("refresh_token") || "",
      expiresAt: nextIstMidnight(),
      lastError: null
    };
    save();
    return true;
  }

  function logout() {
    session = session ? { apiKey: session.apiKey, clientCode: session.clientCode } : null;
    save();
  }

  /** After a "too many requests" reply every call waits until this time. */
  let pauseUntil = 0;
  const isRateLimited = (res, body) => res.status === 403 || res.status === 429 || (body && body.errorcode === "AB1021");

  async function call(path, payload, gateFn) {
    for (let attempt = 0; ; attempt++) {
      if (!connected()) throw new Error("Not logged in to Angel One");
      const wait = pauseUntil - Date.now();
      if (wait > 0) await new Promise((r) => setTimeout(r, wait));
      await gateFn();
      const res = await fetch(`${API}${path}`, { method: "POST", headers: headers(session.apiKey, session.jwt), body: JSON.stringify(payload) });
      const body = await res.json().catch(() => null);
      if (isRateLimited(res, body)) {
        // Back off everything, not just this call: the limit is per account.
        pauseUntil = Math.max(pauseUntil, Date.now() + 15000 * (attempt + 1));
        if (attempt < 2) continue;
        throw new Error("Angel One rate limit reached; retrying later.");
      }
      return handle(res, body);
    }
  }

  function handle(res, body) {
    if (!body || !body.status) {
      const code = body && body.errorcode;
      if (code === "AG8001" || code === "AG8002" || code === "AG8003" || res.status === 401) {
        session = { apiKey: session.apiKey, clientCode: session.clientCode, lastError: "Angel One session expired; log in again." };
        save();
      }
      throw new Error(body ? `${body.message || "SmartAPI error"}${code ? ` (${code})` : ""}` : `SmartAPI HTTP ${res.status}`);
    }
    return body.data;
  }

  // ---------------------------------------------------------------- tokens

  let tokenCache = {};
  try { tokenCache = JSON.parse(localStorage.getItem(TOKENS) || "{}"); } catch (_) {}

  /**
   * Symbol token for an NSE or BSE cash instrument or index. [symbol] is the exchange symbol
   * (RELIANCE, SBIN) or one of the index keys above.
   */
  // ---------------------------------------------------------------- F&O and MCX contracts

  let contractsPromise = null;

  /**
   * The contracts the deploy job extracts daily from Angel One's instrument list
   * (tools/zones/fno-contracts.cjs). The full list is ~40 MB and not readable from a browser.
   */
  function loadContracts() {
    if (!contractsPromise) {
      contractsPromise = fetch("./data/fno-contracts.json", { cache: "no-cache" })
        .then((r) => (r.ok ? r.json() : null))
        .then((d) => (d && Array.isArray(d.contracts) ? d.contracts : []))
        .catch(() => []);
    }
    return contractsPromise;
  }

  const todayIst = () => new Date(Date.now() + IST_MS).toISOString().slice(0, 10);

  /**
   * "FUT:NIFTY" → the nearest unexpired future; "OPT:NIFTY:24400:CE" → the nearest-expiry
   * option at that strike. Null when no such contract is listed.
   */
  async function contract(exchange, ref) {
    const parts = String(ref).split(":");
    if (parts[0] !== "FUT" && parts[0] !== "OPT") return null;
    const today = todayIst();
    const rows = (await loadContracts())
      .filter((c) => c[0] === exchange && c[3] === parts[1] && c[5] >= today)
      .filter((c) => (parts[0] === "FUT" ? c[4] === "FUT" : c[4] === parts[3] && c[6] === Number(parts[2])))
      .sort((a, b) => a[5].localeCompare(b[5]));
    const c = rows[0];
    return c ? { exchange: c[0], tradingsymbol: c[1], token: c[2], name: c[3], kind: c[4], expiry: c[5], strike: c[6], lot: c[7], tick: c[8] } : null;
  }

  async function token(exchange, symbol) {
    const key = `${exchange}:${symbol}`;
    if (KNOWN[key]) return KNOWN[key];
    if (/^(FUT|OPT):/.test(symbol)) {
      // Not cached: the nearest contract rolls at expiry.
      const c = await contract(exchange, symbol);
      if (!c) throw new Error(`No listed contract for ${symbol} on ${exchange}`);
      return c.token;
    }
    if (tokenCache[key]) return tokenCache[key];
    const rows = await call("/rest/secure/angelbroking/order/v1/searchScrip", { exchange, searchscrip: symbol }, searchGate);
    const want = [`${symbol}-EQ`, symbol, `${symbol}-BE`];
    const hit = want.map((w) => (rows || []).find((r) => String(r.tradingsymbol).toUpperCase() === w)).find(Boolean);
    if (!hit) throw new Error(`${symbol} not found on ${exchange}`);
    tokenCache[key] = String(hit.symboltoken);
    try { localStorage.setItem(TOKENS, JSON.stringify(tokenCache)); } catch (_) {}
    return tokenCache[key];
  }

  // ---------------------------------------------------------------- history

  /**
   * Chart timeframe → SmartAPI interval, days of history, and the bar to resample to. The
   * days stay inside SmartAPI's per-interval maximums (1m 30, 5m 100, 15m 200, 1h 400, 1d 2000).
   */
  const HISTORY = {
    "1m": ["ONE_MINUTE", 5],
    "5m": ["FIVE_MINUTE", 90], // shared with 125m
    "15m": ["FIFTEEN_MINUTE", 120], // the same span 75m needs, so both share one request
    "75m": ["FIFTEEN_MINUTE", 120, "75m"],
    "125m": ["FIVE_MINUTE", 90, "125m"],
    "1H": ["ONE_HOUR", 180],
    "1D": ["ONE_DAY", 1990], // also feeds 1W, 1M and 3M from one request
    "1W": ["ONE_DAY", 1990, "1W"],
    "1M": ["ONE_DAY", 1990, "1M"],
    "3M": ["ONE_DAY", 1990, "3M"]
  };

  const istStamp = (ms) => new Date(ms + IST_MS).toISOString().slice(0, 16).replace("T", " ");

  /**
   * Raw getCandleData replies, reused for a while: the 15m and 75m charts and the zone loop all
   * ask for 15-minute bars, and one reply covering the most days serves all of them.
   */
  const rawCache = new Map(); // `${exchange}:${token}:${interval}` → { at, days, rows }
  const RAW_TTL_MS = { ONE_MINUTE: 30000, FIVE_MINUTE: 60000, FIFTEEN_MINUTE: 120000, ONE_HOUR: 300000, ONE_DAY: 900000 };

  async function rawCandles(exchange, symboltoken, interval, days) {
    const key = `${exchange}:${symboltoken}:${interval}`;
    const hit = rawCache.get(key);
    const now = Date.now();
    if (hit && hit.days >= days && now - hit.at < (RAW_TTL_MS[interval] || 60000)) {
      const from = now - days * 86400000;
      return hit.rows.filter((r) => Date.parse(r[0]) >= from);
    }
    const rows = await call("/rest/secure/angelbroking/historical/v1/getCandleData", {
      exchange,
      symboltoken,
      interval,
      fromdate: istStamp(now - days * 86400000),
      todate: istStamp(now)
    }, candleGate);
    rawCache.set(key, { at: now, days, rows: rows || [] });
    return rows || [];
  }

  async function candles(exchange, symbol, tf) {
    const spec = HISTORY[tf];
    if (!spec) throw new Error(`No Angel One history for ${tf}`);
    const [interval, days, resampleTo] = spec;
    const symboltoken = await token(exchange, symbol);
    const rows = await rawCandles(exchange, symboltoken, interval, days);
    const out = (rows || []).map((r) => ({ time: Date.parse(r[0]), open: r[1], high: r[2], low: r[3], close: r[4], volume: r[5] || 0 }))
      .filter((c) => Number.isFinite(c.time) && [c.open, c.high, c.low, c.close].every(Number.isFinite) && c.close > 0);
    const Z = root.PaperPulseZones;
    return resampleTo && Z ? Z.resample(out, resampleTo, exchange === "MCX" ? "MCX" : "NSE") : out;
  }

  /** Up to [days] (max 2000) of daily candles, unresampled, for scans that build their own bars. */
  async function dailyCandles(exchange, symbol, days = 1990) {
    const symboltoken = await token(exchange, symbol);
    const rows = await rawCandles(exchange, symboltoken, "ONE_DAY", Math.min(days, 2000));
    return (rows || []).map((r) => ({ time: Date.parse(r[0]), open: r[1], high: r[2], low: r[3], close: r[4], volume: r[5] || 0 }))
      .filter((c) => Number.isFinite(c.time) && [c.open, c.high, c.low, c.close].every(Number.isFinite) && c.close > 0);
  }

  // ---------------------------------------------------------------- quotes

  /**
   * Last price, day open/high/low and previous close for up to 50 instruments a call.
   * items: [{ exchange, symbol }]; returns Map("EXCHANGE:SYMBOL" → quote).
   */
  async function quotes(items) {
    const byExchange = {};
    const keyOf = {};
    for (const it of items) {
      try {
        const t = await token(it.exchange, it.symbol);
        (byExchange[it.exchange] = byExchange[it.exchange] || []).push(t);
        keyOf[`${it.exchange}:${t}`] = `${it.exchange}:${it.symbol}`;
      } catch (_) {}
    }
    const out = new Map();
    const all = Object.entries(byExchange).flatMap(([ex, list]) => list.map((t) => [ex, t]));
    for (let i = 0; i < all.length; i += 50) {
      const chunk = {};
      all.slice(i, i + 50).forEach(([ex, t]) => (chunk[ex] = chunk[ex] || []).push(t));
      const data = await call("/rest/secure/angelbroking/market/v1/quote/", { mode: "OHLC", exchangeTokens: chunk }, quoteGate);
      for (const q of (data && data.fetched) || []) {
        const key = keyOf[`${q.exchange}:${q.symbolToken}`];
        if (key && Number(q.ltp) > 0) {
          out.set(key, { price: Number(q.ltp), open: Number(q.open), high: Number(q.high), low: Number(q.low), prevClose: Number(q.close) });
        }
      }
    }
    return out;
  }

  root.PaperPulseAngel = {
    login,
    logout,
    fromPublisherRedirect,
    totpFromSecret,
    connected,
    status,
    onChange: (fn) => listeners.add(fn),
    token,
    contract,
    candles,
    dailyCandles,
    quotes,
    HISTORY
  };
})(typeof globalThis !== "undefined" ? globalThis : this);
