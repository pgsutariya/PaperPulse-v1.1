// End-of-day demand/supply zone scan of the Nifty 100.
//
//   node tools/zones/scan.cjs --out web/scans/zones-latest.json
//
// For each constituent it loads daily, weekly and monthly candles from Yahoo Finance, runs the
// same zone detector the charts use (web/shared/zones.js) and lists the stocks whose close is
// inside, or within 3% of, a fresh or once-tested zone. The deploy workflow runs it after the
// NSE close and publishes the JSON with the web app; the app and the web hub read it from there.
//
// It exits non-zero, and writes nothing, if too few symbols load to trust the result.
"use strict";
const fs = require("node:fs");
const path = require("node:path");
const Z = require("../../web/shared/zones.js");

const UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Safari/537.36";
const NSE_LIST = "https://nsearchives.nseindia.com/content/indices/ind_nifty100list.csv";
const FALLBACK_LIST = path.join(__dirname, "../../web/shared/data/nifty100.csv");
const MAX_DISTANCE_PCT = 3;
const FRAMES = [
  { key: "daily", interval: "1d", range: "2y" },
  { key: "weekly", interval: "1wk", range: "10y" },
  { key: "monthly", interval: "1mo", range: "max" }
];

const args = process.argv.slice(2);
const outPath = args.includes("--out") ? args[args.indexOf("--out") + 1] : "web/scans/zones-latest.json";
const limit = args.includes("--limit") ? Number(args[args.indexOf("--limit") + 1]) : Infinity;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function parseCsv(text) {
  const lines = text.trim().split(/\r?\n/);
  const head = lines.shift().split(",").map((h) => h.trim());
  const col = (name) => head.indexOf(name);
  // Company names can contain commas only inside quotes; NSE's file has none, but be safe.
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

async function fetchCandles(symbol, frame) {
  const ticker = encodeURIComponent(`${symbol}.NS`);
  for (let attempt = 0; attempt < 4; attempt++) {
    const host = attempt % 2 === 0 ? "query1" : "query2";
    const url = `https://${host}.finance.yahoo.com/v8/finance/chart/${ticker}?interval=${frame.interval}&range=${frame.range}`;
    try {
      const res = await fetch(url, { headers: { "User-Agent": UA, Accept: "application/json" } });
      if (res.status === 429 || res.status >= 500) {
        await sleep(1500 * (attempt + 1));
        continue;
      }
      if (!res.ok) return null;
      const json = await res.json();
      const r = json && json.chart && json.chart.result && json.chart.result[0];
      if (!r || !Array.isArray(r.timestamp)) return null;
      const q = r.indicators.quote[0];
      const out = [];
      for (let i = 0; i < r.timestamp.length; i++) {
        const o = q.open[i], h = q.high[i], l = q.low[i], c = q.close[i];
        if (![o, h, l, c].every(Number.isFinite)) continue;
        out.push({ time: r.timestamp[i] * 1000, open: o, high: h, low: l, close: c, volume: q.volume[i] || 0 });
      }
      return out;
    } catch (_) {
      await sleep(1000 * (attempt + 1));
    }
  }
  return null;
}

const round = (v) => Math.round(v * 100) / 100;

async function main() {
  const { rows, source } = await loadUniverse();
  const universe = rows.slice(0, limit);
  const results = {};
  for (const f of FRAMES) results[f.key] = { demand: [], supply: [] };
  const failures = [];
  let scanned = 0;
  let lastDaily = 0;

  let next = 0;
  async function worker() {
    while (next < universe.length) {
      const stock = universe[next++];
      let ok = true;
      for (const frame of FRAMES) {
        const candles = await fetchCandles(stock.symbol, frame);
        if (!candles || candles.length < 20) {
          ok = false;
          failures.push(`${stock.symbol} ${frame.key}`);
          continue;
        }
        if (frame.key === "daily") lastDaily = Math.max(lastDaily, candles[candles.length - 1].time);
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
            zoneStart: new Date(hit.startTime).toISOString().slice(0, 10)
          });
        }
        await sleep(150);
      }
      if (ok) scanned++;
    }
  }
  await Promise.all(Array.from({ length: 4 }, worker));

  for (const f of FRAMES) {
    for (const kind of ["demand", "supply"]) {
      results[f.key][kind].sort((a, b) => (b.inside - a.inside) || a.distancePct - b.distancePct || b.score - a.score);
    }
  }

  const minimum = Math.min(universe.length, 80);
  if (scanned < minimum) {
    console.error(`Only ${scanned} of ${universe.length} symbols loaded on every timeframe (need ${minimum}). Not writing a scan.`);
    console.error(`Failures: ${failures.slice(0, 20).join(", ")}${failures.length > 20 ? " …" : ""}`);
    process.exit(1);
  }

  const asOf = lastDaily ? new Date(lastDaily + 330 * 60000).toISOString().slice(0, 10) : null;
  const doc = {
    generatedAt: new Date().toISOString(),
    asOf,
    universe: { name: "Nifty 100", source, count: universe.length, scanned },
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
  console.log(`Scanned ${scanned}/${universe.length} (${source}), as of ${asOf}. ${counts}. Wrote ${outPath}`);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
