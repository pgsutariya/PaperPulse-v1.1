// Tests for tools/zones/fno-contracts.cjs. Run: node --test tools/zones/fno-contracts.test.cjs
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const { extract, isoExpiry } = require("./fno-contracts.cjs");

const row = (exch, symbol, name, type, expiry, strike, lot, tick, token) =>
  ({ exch_seg: exch, symbol, name, instrumenttype: type, expiry, strike: String(strike * 100), lotsize: String(lot), tick_size: String(tick * 100), token: String(token) });

test("isoExpiry", () => {
  assert.equal(isoExpiry("29DEC2026"), "2026-12-29");
  assert.equal(isoExpiry(""), null);
});

test("extract keeps live futures and the nearest two option expiries", () => {
  const rows = [
    row("NFO", "NIFTY24NOV26FUT", "NIFTY", "FUTIDX", "24NOV2026", -0.01, 65, 0.1, 1),
    row("NFO", "NIFTY29DEC26FUT", "NIFTY", "FUTIDX", "29DEC2026", -0.01, 65, 0.1, 2),
    row("NFO", "NIFTY15DEC2624400CE", "NIFTY", "OPTIDX", "15DEC2026", 24400, 65, 0.05, 3),
    row("NFO", "NIFTY22DEC2624400PE", "NIFTY", "OPTIDX", "22DEC2026", 24400, 65, 0.05, 4),
    row("NFO", "NIFTY29DEC2624400CE", "NIFTY", "OPTIDX", "29DEC2026", 24400, 65, 0.05, 5),
    row("MCX", "GOLDM05JAN27FUT", "GOLDM", "FUTCOM", "05JAN2027", 0, 100, 1, 6),
    row("MCX", "GOLDM29DEC26150500CE", "GOLDM", "OPTFUT", "29DEC2026", 150500, 100, 0.5, 7),
    row("NSE", "RELIANCE-EQ", "RELIANCE", "", "", -0.01, 1, 0.05, 8)
  ];
  const d = extract(rows, "2026-12-10");
  const syms = d.contracts.map((c) => c[1]);
  assert.ok(!syms.includes("NIFTY24NOV26FUT")); // expired
  assert.ok(syms.includes("NIFTY29DEC26FUT"));
  assert.ok(syms.includes("NIFTY15DEC2624400CE"));
  assert.ok(syms.includes("NIFTY22DEC2624400PE"));
  assert.ok(!syms.includes("NIFTY29DEC2624400CE")); // third expiry
  assert.ok(syms.includes("GOLDM05JAN27FUT"));
  assert.ok(!syms.includes("GOLDM29DEC26150500CE")); // MCX options not extracted
  assert.ok(!syms.includes("RELIANCE-EQ"));
  const ce = d.contracts.find((c) => c[1] === "NIFTY15DEC2624400CE");
  assert.deepEqual(ce, ["NFO", "NIFTY15DEC2624400CE", "3", "NIFTY", "CE", "2026-12-15", 24400, 65, 0.05]);
});
