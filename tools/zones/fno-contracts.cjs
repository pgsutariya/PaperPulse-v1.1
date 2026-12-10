// Extracts the F&O and MCX contracts the web app trades from Angel One's public instrument list.
//
//   node tools/zones/fno-contracts.cjs --out web/data/fno-contracts.json
//
// The list (OpenAPIScripMaster.json) is ~40 MB and its server sends no CORS headers, so a browser
// cannot read it. The deploy workflow runs this daily and publishes a small file instead: the
// futures for each underlying below, and options for the nearest two expiries of the index
// underlyings. No credentials are needed; the list is public.
"use strict";
const fs = require("node:fs");
const path = require("node:path");

const SOURCES = [
  "https://margincalculator.angelone.in/OpenAPI_File/files/OpenAPIScripMaster.json",
  "https://margincalculator.angelbroking.com/OpenAPI_File/files/OpenAPIScripMaster.json"
];

/** [exchange, underlying name, include options for the nearest N expiries (0 = futures only)] */
const UNDERLYINGS = [
  ["NFO", "NIFTY", 2],
  ["NFO", "BANKNIFTY", 2],
  ["MCX", "GOLDM", 0],
  ["MCX", "SILVERM", 0],
  ["MCX", "CRUDEOIL", 0],
  ["MCX", "NATURALGAS", 0]
];

const MONTHS = { JAN: 0, FEB: 1, MAR: 2, APR: 3, MAY: 4, JUN: 5, JUL: 6, AUG: 7, SEP: 8, OCT: 9, NOV: 10, DEC: 11 };

/** "29DEC2026" → "2026-12-29", or null. */
function isoExpiry(s) {
  const m = /^(\d{2})([A-Z]{3})(\d{4})$/.exec(String(s || ""));
  if (!m || !(m[2] in MONTHS)) return null;
  return `${m[3]}-${String(MONTHS[m[2]] + 1).padStart(2, "0")}-${m[1]}`;
}

/**
 * Pure extraction, separated for the tests. rows: the instrument list; today: "YYYY-MM-DD"
 * (IST). Returns { generatedAt, contracts: [[exchange, tradingsymbol, token, name, kind,
 * expiry, strike, lot, tick]] } with strike in rupees and tick in rupees.
 */
function extract(rows, today) {
  const out = [];
  for (const [exchange, name, optionExpiries] of UNDERLYINGS) {
    const mine = rows.filter((r) => r.exch_seg === exchange && r.name === name);
    const futures = mine.filter((r) => /^FUT/.test(r.instrumenttype));
    for (const r of futures) {
      const expiry = isoExpiry(r.expiry);
      if (!expiry || expiry < today) continue;
      out.push([exchange, r.symbol, String(r.token), name, "FUT", expiry, null, Number(r.lotsize), Number(r.tick_size) / 100]);
    }
    if (optionExpiries > 0) {
      const options = mine.filter((r) => /^OPT/.test(r.instrumenttype));
      const expiries = [...new Set(options.map((r) => isoExpiry(r.expiry)).filter((e) => e && e >= today))].sort().slice(0, optionExpiries);
      for (const r of options) {
        const expiry = isoExpiry(r.expiry);
        if (!expiries.includes(expiry)) continue;
        const kind = r.symbol.endsWith("CE") ? "CE" : r.symbol.endsWith("PE") ? "PE" : null;
        if (!kind) continue;
        out.push([exchange, r.symbol, String(r.token), name, kind, expiry, Number(r.strike) / 100, Number(r.lotsize), Number(r.tick_size) / 100]);
      }
    }
  }
  out.sort((a, b) => (a[0] + a[3] + a[5] + a[4] + String(a[6]).padStart(9, "0")).localeCompare(b[0] + b[3] + b[5] + b[4] + String(b[6]).padStart(9, "0")));
  return {
    generatedAt: new Date().toISOString(),
    source: "Angel One OpenAPIScripMaster",
    columns: ["exchange", "tradingsymbol", "token", "name", "kind", "expiry", "strike", "lot", "tick"],
    contracts: out
  };
}

async function main() {
  const outPath = process.argv.includes("--out") ? process.argv[process.argv.indexOf("--out") + 1] : "web/data/fno-contracts.json";
  let rows = null;
  let lastError = null;
  for (const url of SOURCES) {
    try {
      const res = await fetch(url);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      rows = await res.json();
      break;
    } catch (e) {
      lastError = e;
    }
  }
  if (!Array.isArray(rows) || rows.length < 1000) {
    console.error(`Could not load the Angel One instrument list: ${lastError ? lastError.message : "empty"}`);
    process.exit(1);
  }
  const today = new Date(Date.now() + 330 * 60000).toISOString().slice(0, 10);
  const doc = extract(rows, today);
  const futures = doc.contracts.filter((c) => c[4] === "FUT").length;
  if (futures < UNDERLYINGS.length) {
    console.error(`Only ${futures} futures found; the list format may have changed. Not writing.`);
    process.exit(1);
  }
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, JSON.stringify(doc) + "\n");
  console.log(`Wrote ${doc.contracts.length} contracts (${futures} futures) to ${outPath}`);
}

if (require.main === module) {
  main().catch((e) => {
    console.error(e);
    process.exit(1);
  });
}

module.exports = { extract, isoExpiry, UNDERLYINGS };
