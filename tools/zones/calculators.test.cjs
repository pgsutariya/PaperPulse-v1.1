// Unit tests for web/shared/calculators.js. Run: node --test tools/zones/calculators.test.cjs
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const C = require("../../web/shared/calculators.js");

const near = (a, b, eps = 1e-6) => assert.ok(Math.abs(a - b) < eps, `${a} ≈ ${b}`);

test("position size keeps the loss within the risk budget", () => {
  const r = C.positionSize({ capital: 500000, riskPct: 1, entry: 1450, stop: 1430 });
  assert.equal(r.ok, true);
  near(r.riskBudget, 5000);
  near(r.riskPerShare, 20);
  assert.equal(r.quantity, 250);
  near(r.capitalRequired, 362500);
  near(r.actualRisk, 5000);
});

test("position size respects lots and capital", () => {
  const lots = C.positionSize({ capital: 500000, riskPct: 1, entry: 1450, stop: 1430, lotSize: 75 });
  assert.equal(lots.quantity, 225);
  const capped = C.positionSize({ capital: 100000, riskPct: 2, entry: 1000, stop: 999 });
  assert.equal(capped.quantity, 100); // 2000 risk would buy 2000 shares, capital buys 100
  assert.equal(capped.notes.length, 1);
  assert.equal(C.positionSize({ capital: 0, riskPct: 1, entry: 10, stop: 9 }).ok, false);
});

test("risk reward and break-even win rate", () => {
  const r = C.riskReward({ direction: "long", entry: 100, stop: 95, target: 110 });
  near(r.ratio, 2);
  near(r.breakEvenWinRate, 100 / 3);
  assert.deepEqual(r.targets.map((t) => t.price), [105, 110, 115]);
  const s = C.riskReward({ direction: "short", entry: 100, stop: 104, target: 92 });
  near(s.ratio, 2);
  assert.deepEqual(s.targets.map((t) => t.price), [96, 92, 88]);
  assert.equal(C.riskReward({ direction: "long", entry: 100, stop: 105, target: 110 }).ok, false);
});

test("stop loss from zone, percentage and ATR", () => {
  const z = C.stopLossTarget({ method: "zone", entry: 200, distal: 195, bufferPct: 0.2 });
  near(z.stop, 194.61);
  const p = C.stopLossTarget({ method: "percent", direction: "short", entry: 200, pct: 2 });
  near(p.stop, 204);
  near(p.targets[1].price, 192);
  const a = C.stopLossTarget({ method: "atr", entry: 200, atr: 4, multiple: 1.5 });
  near(a.stop, 194);
  near(a.targets[2].price, 218);
});

test("stock average and averaging down", () => {
  const r = C.stockAverage({ buys: [{ price: 100, quantity: 10 }, { price: 80, quantity: 10 }], marketPrice: 70, targetAverage: 85 });
  near(r.average, 90);
  assert.equal(r.quantity, 20);
  near(r.invested, 1800);
  assert.equal(r.averaging.possible, true);
  assert.equal(r.averaging.shares, 7); // 20*(90-85)/(85-70) = 6.67 → 7
  assert.ok(r.averaging.newAverage <= 85);
  assert.equal(C.stockAverage({ buys: [{ price: 100, quantity: 1 }], marketPrice: 110, targetAverage: 90 }).averaging.possible, false);
});

test("pivot points", () => {
  const c = C.pivots({ high: 110, low: 90, close: 100, method: "classic" });
  const get = (r, n) => r.levels.find((l) => l.name === n).price;
  near(get(c, "P"), 100);
  near(get(c, "R1"), 110);
  near(get(c, "S1"), 90);
  near(get(c, "R2"), 120);
  near(get(c, "R3"), 130);
  const cam = C.pivots({ high: 110, low: 90, close: 100, method: "camarilla" });
  near(get(cam, "R4"), 111);
  near(get(cam, "S3"), 94.5);
  const w = C.pivots({ high: 110, low: 90, close: 104, method: "woodie" });
  near(get(w, "P"), 102);
  const cpr = C.pivots({ high: 110, low: 90, close: 104, method: "cpr" });
  near(get(cpr, "BC"), 100);
  near(get(cpr, "TC"), (2 * 304) / 3 - 100);
  const fib = C.pivots({ high: 110, low: 90, close: 100, method: "fibonacci" });
  near(get(fib, "R1"), 107.64);
});

test("fibonacci retracements and extensions", () => {
  const up = C.fibonacci({ swingHigh: 200, swingLow: 100, direction: "up" });
  near(up.retracements.find((x) => x.ratio === 0.618).price, 138.2);
  near(up.extensions.find((x) => x.ratio === 1.618).price, 261.8);
  const down = C.fibonacci({ swingHigh: 200, swingLow: 100, direction: "down" });
  near(down.retracements.find((x) => x.ratio === 0.5).price, 150);
  near(down.extensions.find((x) => x.ratio === 1.272).price, 72.8);
});

test("zone score", () => {
  assert.equal(C.zoneScore({ freshness: "fresh", legOut: "two", baseCount: 2 }).total, 7);
  const r = C.zoneScore({ freshness: "once", legOut: "one", baseCount: 4, context: "full" });
  assert.equal(r.total, 3.5);
  assert.equal(r.grade, "C");
  assert.equal(r.notes.length, 1);
  assert.equal(C.zoneScore({ freshness: "fresh", legOut: "two", baseCount: 7 }).ok, false);
});

test("alert planner", () => {
  const p = C.plan({ symbol: "reliance", direction: "long", entry: 1450, stop: 1430, target: 1490, budget: 5000 });
  assert.equal(p.symbol, "RELIANCE");
  near(p.ratio, 2);
  assert.equal(p.quantity, 250);
  near(p.totalReward, 10000);
  const text = C.planText(p, new Date(Date.UTC(2026, 11, 10, 4, 0)));
  assert.match(text, /RELIANCE/);
  assert.match(text, /Reward:risk: 1:2.00/);
});
