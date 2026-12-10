// End-of-day demand/supply zone scan of the Nifty 100.
//
//   node tools/zones/scan.cjs --out web/scans/zones-latest.json
//   node tools/zones/scan.cjs --source fixture --out /tmp/scan.json   (offline, synthetic data)
//
// For each constituent it loads about five years of daily candles from Angel One SmartAPI,
// builds weekly and monthly bars from them, runs the zone detector the charts use
// (web/shared/zones.js) and lists the stocks whose close is inside, or within 3% of, a fresh or
// once-tested zone. The deploy workflow runs it after the NSE close and publishes the JSON with
// the web app; the app and the web hub read it from there.
//
// Angel One needs ANGEL_API_KEY, ANGEL_CLIENT_CODE, ANGEL_PIN and ANGEL_TOTP_SECRET in the
// environment. Without them the script says so and exits 0 without writing anything, so the
// deploy goes ahead with no scan. It exits non-zero, writing nothing, if too few symbols load.
"use strict";
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const Z = require("../../web/shared/zones.js");

const NSE_LIST = "https://nsearchives.nseindia.com/content/indices/ind_nifty100list.csv";
const FALLBACK_LIST = path.join(__dirname, "../../web/shared/data/nifty100.csv");
const SCRIP_MASTER = "https://margincalculator.angelone.in/OpenAPI_File/files/OpenAPIScripMaster.json";
const API = "https://apiconnect.angelone.in";
const UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Safari/537.36";
const MAX_DISTANCE_PCT = 3;
const HISTORY_DAYS = 1990; // getCandleData allows up to 2000 days of ONE_DAY candles
const REQUEST_GAP_MS = 1600; // under Angel One's 40 candle requests a minute
const FRAMES = [{ key: "daily", tf: null }, { key: "weekly", tf: "1W" }, { key: "monthly", tf: "1M" }];

const args = process.argv.slice(2);
const arg = (name, dflt) => (args.includes(name) ? args[args.indexOf(name) + 1] : dflt);
const outPath = arg("--out", "web/scans/zones-latest.json");
const limit = Number(arg("--limit", "Infinity"));
const sourceName = arg("--source", "angel");

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function parseCsv(text) {
  const lines = text.trim().split(/\r?\n/);
  const head = lines.shift().split(",").map((h) => h.trim());
  const col = (name) => head.indexOf(name);
  const split = (line) => line.match(/("([^"]*)"|[^,]+)/g).map((v) => v.replace(/^"|"$/g, "").trim());
  return lines.map(split).map((r) => ({ name: r[col("Company Name")], industry: r[col("Industry")], symbol: r[col("Symbol")] }))
    .filter((r) => r.symbol);
}

async function loadUniverse() {
  try {
    const res = await fetch(NSE_LIST, { headers: { "User-Agent": UA } });
    if (res.ok) {
      const rows = parseCsv(await res.text());
      if (rows.length >= 90) return { rows, source: "NSE index constituents file" };
    }
  } catch (_) {}
  return { rows: parseCsv(fs.readFileSync(FALLBACK_LIST, "utf8")), source: "bundled list (NSE file unavailable)" };
}

// ---------------------------------------------------------------- Angel One

/** RFC 6238 TOTP (SHA-1, 30 s, 6 digits) from a base32 secret. */
function totp(secret, now = Date.now()) {
  const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
  const clean = secret.replace(/[\s=-]/g, "").toUpperCase();
  let bits = "";
  for (const ch of clean) {
    const v = alphabet.indexOf(ch);
    if (v < 0) throw new Error("TOTP secret is not base32");
    bits += v.toString(2).padStart(5, "0");
  }
  const key = Buffer.from(bits.match(/.{8}/g).map((b) => parseInt(b, 2)));
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(now / 30000)));
  const h = crypto.createHmac("sha1", key).update(counter).digest();
  const o = h[h.length - 1] & 0xf;
  const code = ((h.readUInt32BE(o) & 0x7fffffff) % 1000000).toString();
  return code.padStart(6, "0");
}

function angelHeaders(apiKey, jwt) {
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

async function angelSource() {
  const env = process.env;
  const need = ["ANGEL_API_KEY", "ANGEL_CLIENT_CODE", "ANGEL_PIN", "ANGEL_TOTP_SECRET"];
  const missing = need.filter((k) => !env[k]);
  if (missing.length) return { skip: `Angel One secrets not set (${missing.join(", ")}); skipping the scan.` };
  const apiKey = env.ANGEL_API_KEY;
  const login = await fetch(`${API}/rest/auth/angelbroking/user/v1/loginByPassword`, {
    method: "POST",
    headers: angelHeaders(apiKey),
    body: JSON.stringify({ clientcode: env.ANGEL_CLIENT_CODE, password: env.ANGEL_PIN, totp: totp(env.ANGEL_TOTP_SECRET) })
  });
  const loginBody = await login.json().catch(() => null);
  if (!login.ok || !loginBody || !loginBody.status) {
    throw new Error(`Angel One login failed: HTTP ${login.status} ${loginBody ? `${loginBody.errorcode || ""} ${loginBody.message || ""}` : "(non-JSON reply; the API may block this network)"}`);
  }
  const jwt = loginBody.data.jwtToken;
  const master = await (await fetch(SCRIP_MASTER, { headers: { "User-Agent": UA } })).json();
  const tokens = new Map();
  for (const s of master) if (s.exch_seg === "NSE" && /-EQ$/.test(s.symbol)) tokens.set(s.symbol.slice(0, -3), s.token);

  const fmt = (ms) => new Date(ms + 330 * 60000).toISOString().slice(0, 16).replace("T", " ");
  return {
    name: "Angel One SmartAPI daily candles",
    async daily(symbol) {
      const token = tokens.get(symbol);
      if (!token) throw new Error("not in Scrip Master");
      const now = Date.now();
      for (let attempt = 0; attempt < 3; attempt++) {
        await sleep(REQUEST_GAP_MS);
        const res = await fetch(`${API}/rest/secure/angelbroking/historical/v1/getCandleData`, {
          method: "POST",
          headers: angelHeaders(apiKey, jwt),
          body: JSON.stringify({ exchange: "NSE", symboltoken: token, interval: "ONE_DAY", fromdate: fmt(now - HISTORY_DAYS * 86400000), todate: fmt(now) })
        });
        if (res.status === 403 || res.status === 429) { await sleep(5000 * (attempt + 1)); continue; }
        const body = await res.json().catch(() => null);
        if (!res.ok || !body || !body.status) throw new Error(`HTTP ${res.status} ${body ? body.message || body.errorcode || "" : ""}`.trim());
        return (body.data || []).map((r) => ({ time: Date.parse(r[0]), open: r[1], high: r[2], low: r[3], close: r[4], volume: r[5] || 0 }))
          .filter((c) => [c.open, c.high, c.low, c.close].every(Number.isFinite) && Number.isFinite(c.time));
      }
      throw new Error("rate limited");
    }
  };
}

/** Synthetic daily candles, so the pipeline can be run without credentials or network. */
function fixtureSource() {
  const S = require("./series.cjs");
  return {
    name: "synthetic fixture (not market data)",
    async daily(symbol) {
      let seed = 0;
      for (const ch of symbol) seed = (seed * 31 + ch.charCodeAt(0)) >>> 0;
      return Z.resample(S.randomWalk(seed || 1, 300), "1D");
    }
  };
}

const round = (v) => Math.round(v * 100) / 100;

async function main() {
  const source = sourceName === "fixture" ? fixtureSource() : await angelSource();
  if (source.skip) {
    console.log(source.skip);
    return;
  }
  const { rows, source: listSource } = await loadUniverse();
  const universe = rows.slice(0, limit);
  const results = {};
  for (const f of FRAMES) results[f.key] = { demand: [], supply: [] };
  const failures = [];
  let scanned = 0;
  let lastDaily = 0;

  for (const stock of universe) {
    let daily;
    try {
      daily = await source.daily(stock.symbol);
    } catch (e) {
      failures.push(`${stock.symbol}: ${e.message}`);
      continue;
    }
    if (!daily || daily.length < 20) {
      failures.push(`${stock.symbol}: only ${daily ? daily.length : 0} candles`);
      continue;
    }
    scanned++;
    lastDaily = Math.max(lastDaily, daily[daily.length - 1].time);
    for (const frame of FRAMES) {
      const candles = frame.tf ? Z.resample(daily, frame.tf) : daily;
      for (const kind of ["demand", "supply"]) {
        const hit = Z.scanCandles(candles, kind, MAX_DISTANCE_PCT);
        if (!hit) continue;
        results[frame.key][kind].push({
          symbol: stock.symbol,
          name: stock.name,
          industry: stock.industry,
          pattern: hit.pattern,
          context: hit.context,
          close: round(hit.close),
          proximal: round(hit.proximal),
          distal: round(hit.distal),
          distancePct: round(hit.distancePct),
          inside: hit.inside,
          score: hit.score,
          tests: hit.tests,
          zoneStart: new Date(hit.startTime + 330 * 60000).toISOString().slice(0, 10)
        });
      }
    }
  }

  for (const f of FRAMES) {
    for (const kind of ["demand", "supply"]) {
      results[f.key][kind].sort((a, b) => (b.inside - a.inside) || a.distancePct - b.distancePct || b.score - a.score);
    }
  }

  const minimum = Math.min(universe.length, 80);
  if (scanned < minimum) {
    console.error(`Only ${scanned} of ${universe.length} symbols loaded (need ${minimum}). Not writing a scan.`);
    console.error(`Failures: ${failures.slice(0, 20).join(", ")}${failures.length > 20 ? " …" : ""}`);
    process.exit(1);
  }

  const asOf = lastDaily ? new Date(lastDaily + 330 * 60000).toISOString().slice(0, 10) : null;
  const doc = {
    generatedAt: new Date().toISOString(),
    asOf,
    universe: { name: "Nifty 100", source: `${source.name}; constituents from ${listSource}`, count: universe.length, scanned },
    method: {
      maxDistancePct: MAX_DISTANCE_PCT,
      zones: "Fresh or once-tested zones; body-to-wick lines; score out of 7 (freshness 3, leg-out 2, base 2).",
      detector: "web/shared/zones.js"
    },
    frames: results,
    failures
  };
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, JSON.stringify(doc) + "\n");
  const counts = FRAMES.map((f) => `${f.key}: ${results[f.key].demand.length} demand / ${results[f.key].supply.length} supply`).join(", ");
  console.log(`Scanned ${scanned}/${universe.length} (${source.name}), as of ${asOf}. ${counts}. Wrote ${outPath}`);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
