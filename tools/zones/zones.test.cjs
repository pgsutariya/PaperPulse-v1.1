// Unit tests for web/shared/zones.js. Run: node --test tools/zones/
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const Z = require("../../web/shared/zones.js");

const T0 = Date.UTC(2026, 0, 5, 3, 45); // Monday 09:15 IST
const STEP = 24 * 60 * 60 * 1000;

/** Candles from [o, h, l, c] rows, one day apart. */
function bars(rows, start = T0, step = STEP) {
  return rows.map(([o, h, l, c], i) => ({ time: start + i * step, open: o, high: h, low: l, close: c, volume: 1 }));
}

// Leg-in down, two base candles, two exciting leg-out candles closing above the leg-in high.
const DBR = [
  [110, 111, 100, 101], // exciting down (body 9 of 11)
  [101, 103, 99, 101.5], // base
  [101.5, 102.5, 99.5, 101], // base
  [101, 108, 100.5, 107.5], // exciting up
  [107.5, 113, 107, 112.5], // exciting up, closes above leg-in high 111
  [112.5, 114, 111.5, 113] // base, drifts
];

test("classify uses the 50% body rule", () => {
  assert.equal(Z.classify({ open: 10, high: 12, low: 8, close: 11 }), "base"); // body 1 of 4
  assert.equal(Z.classify({ open: 10, high: 13, low: 9.5, close: 12.5 }), "up");
  assert.equal(Z.classify({ open: 12, high: 12.2, low: 9, close: 9.2 }), "down");
  assert.equal(Z.classify({ open: 10, high: 10, low: 10, close: 10 }), "base");
});

test("DBR demand zone with body-to-wick lines and a 7/7 score", () => {
  const zones = Z.detectZones(bars(DBR));
  assert.equal(zones.length, 1);
  const z = zones[0];
  assert.equal(z.kind, "demand");
  assert.equal(z.pattern, "DBR");
  assert.equal(z.context, "REV");
  assert.equal(z.proximal, 101.5); // highest base body
  assert.equal(z.distal, 99); // lowest wick of base and first leg-out
  assert.equal(z.baseCount, 2);
  assert.equal(z.legOutCount, 2);
  assert.equal(z.tests, 0);
  assert.deepEqual(z.score, { freshness: 3, legOut: 2, base: 2, total: 7 });
  assert.equal(Z.zoneLabel(z), "DBR REV · 7/7 · FRESH");
});

test("a body back at the proximal line is one test, and price must leave before another", () => {
  const rows = DBR.concat([
    [113, 113.5, 101, 101.2], // body bottom 101.2 <= 101.5: test 1
    [101.2, 102, 100, 101.4], // still inside: same visit
    [101.4, 106, 101.3, 105.5], // body back above, but low 101.3 not above proximal: still inside
    [105.5, 108, 104, 107] // low above proximal: left the zone
  ]);
  const original = (list) => list.find((z) => z.startTime === T0 + STEP);
  const z = original(Z.detectZones(bars(rows)));
  assert.equal(z.tests, 1);
  assert.equal(z.score.freshness, 1.5);
  assert.equal(z.score.total, 5.5);

  const twice = rows.concat([[107, 107.5, 100.5, 101]]); // second visit
  assert.equal(original(Z.detectZones(bars(twice), { maxTests: 1 })), undefined);
  assert.equal(original(Z.detectZones(bars(twice))).tests, 2);
});

test("a close below the distal line breaks the zone", () => {
  const rows = DBR.concat([[113, 113.5, 97, 98]]);
  assert.equal(Z.detectZones(bars(rows)).filter((z) => z.kind === "demand").length, 0);
});

test("no zone without good closing beyond the leg-in", () => {
  const rows = [
    [110, 111, 100, 101],
    [101, 103, 99, 101.5],
    [101.5, 106, 101, 105.5], // exciting up but closes below 111
    [105.5, 106.5, 104, 105], // base
    [105, 106, 103.5, 104.6]
  ];
  assert.equal(Z.detectZones(bars(rows)).filter((z) => z.kind === "demand").length, 0);
});

test("a base longer than six candles is not a zone; four or five base candles score 1", () => {
  const base = [101, 102, 100, 101.2];
  const seven = [[110, 111, 100, 101]].concat(Array(7).fill(base)).concat([[101, 113, 100.5, 112.5]]);
  assert.equal(Z.detectZones(bars(seven)).length, 0);
  const five = [[110, 111, 100, 101]].concat(Array(5).fill(base)).concat([[101, 113, 100.5, 112.5]]);
  const z = Z.detectZones(bars(five))[0];
  assert.equal(z.baseCount, 5);
  assert.equal(z.score.base, 1);
  assert.equal(z.score.legOut, 1);
  assert.equal(z.score.total, 5);
});

test("one exciting leg-out candle with a gap scores the full 2", () => {
  const rows = [
    [110, 111, 100, 101],
    [101, 103, 99, 101.5],
    [104, 113, 103.5, 112.5], // gaps above the base high 103
    [112.5, 113, 111.8, 112.6]
  ];
  const z = Z.detectZones(bars(rows))[0];
  assert.equal(z.gap, true);
  assert.equal(z.legOutCount, 1);
  assert.equal(z.score.legOut, 2);
});

test("RBR, RBD and DBD patterns", () => {
  const rbr = Z.detectZones(bars([
    [90, 100.5, 89.5, 100], [100, 101.5, 99.5, 100.4], [100.4, 109, 100, 108.5], [108.5, 109, 107.8, 108.6]
  ]))[0];
  assert.equal(rbr.pattern, "RBR");
  assert.equal(rbr.context, "CONT");

  const rbd = Z.detectZones(bars([
    [90, 100.5, 89.5, 100], [100, 101.5, 99.5, 100.4], [100.4, 100.6, 88, 88.5], [88.5, 89, 87.8, 88.6]
  ]))[0];
  assert.equal(rbd.kind, "supply");
  assert.equal(rbd.pattern, "RBD");
  assert.equal(rbd.proximal, 100); // lowest base body
  assert.equal(rbd.distal, 101.5); // highest wick

  const dbd = Z.detectZones(bars([
    [110, 110.5, 100, 100.5], [100.5, 101.5, 99.5, 100.2], [100.2, 100.4, 90, 90.5], [90.5, 91, 89.8, 90.6]
  ]))[0];
  assert.equal(dbd.pattern, "DBD");
  assert.equal(dbd.kind, "supply");
});

test("WB: a leg-in straight into an opposite leg-out", () => {
  const z = Z.detectZones(bars([
    [110, 110.5, 100, 100.5], // down
    [100.6, 112, 100.2, 111.5], // up, closes above leg-in high 110.5
    [111.5, 112.2, 111, 111.8]
  ]))[0];
  assert.equal(z.pattern, "WB");
  assert.equal(z.kind, "demand");
  assert.equal(z.baseCount, 0);
  assert.equal(z.proximal, 100.6); // higher of the two body bottoms
  assert.equal(z.distal, 100); // lower of the two lows
  assert.equal(z.score.base, 2);
});

test("tradePlan puts entry at proximal, stop beyond distal, target at 2R", () => {
  const z = Z.detectZones(bars(DBR))[0];
  const p = Z.tradePlan(z, 2);
  assert.equal(p.side, "BUY");
  assert.equal(p.entry, 101.5);
  assert.ok(Math.abs(p.stop - (99 - 0.125)) < 1e-9); // 5% of the 2.5 height
  assert.ok(Math.abs(p.target - (101.5 + 2 * 2.625)) < 1e-9);
});

test("scoreFromInputs matches the zone rules", () => {
  assert.deepEqual(Z.scoreFromInputs("fresh", "two", 2), { freshness: 3, legOut: 2, base: 2, total: 7 });
  assert.deepEqual(Z.scoreFromInputs("once", "one", 4), { freshness: 1.5, legOut: 1, base: 1, total: 3.5 });
  assert.deepEqual(Z.scoreFromInputs("more", "oneGap", 6), { freshness: 0, legOut: 2, base: 0, total: 2 });
});

test("75-minute bars start at 09:15, 10:30, 11:45, 13:00 and 14:15 IST every day", () => {
  const m15 = [];
  for (let day = 0; day < 2; day++) {
    for (let i = 0; i < 25; i++) {
      const t = T0 + day * STEP + i * 15 * 60000;
      m15.push({ time: t, open: i, high: i + 1, low: i - 1, close: i + 0.5, volume: 10 });
    }
  }
  const out = Z.resample(m15, "75m");
  assert.equal(out.length, 10);
  const ist = (ms) => new Date(ms + 330 * 60000).toISOString().slice(11, 16);
  assert.deepEqual(out.slice(0, 5).map((c) => ist(c.time)), ["09:15", "10:30", "11:45", "13:00", "14:15"]);
  assert.deepEqual(out.slice(5).map((c) => ist(c.time)), ["09:15", "10:30", "11:45", "13:00", "14:15"]);
  assert.equal(out[0].open, 0);
  assert.equal(out[0].close, 4.5);
  assert.equal(out[0].high, 5);
  assert.equal(out[0].low, -1);
  assert.equal(out[0].volume, 50);
});

test("125-minute bars start at 09:15, 11:20 and 13:25 IST", () => {
  const m5 = [];
  for (let i = 0; i < 75; i++) m5.push({ time: T0 + i * 5 * 60000, open: 1, high: 2, low: 0.5, close: 1.5 });
  const out = Z.resample(m5, "125m");
  const ist = (ms) => new Date(ms + 330 * 60000).toISOString().slice(11, 16);
  assert.deepEqual(out.map((c) => ist(c.time)), ["09:15", "11:20", "13:25"]);
});

test("weekly, monthly and quarterly bars follow the IST calendar", () => {
  const days = [];
  for (let i = 0; i < 120; i++) days.push({ time: Date.UTC(2026, 0, 1, 3, 45) + i * STEP, open: 1, high: 2, low: 0.5, close: 1.5 });
  const istDate = (ms) => new Date(ms + 330 * 60000).toISOString().slice(0, 10);
  const w = Z.resample(days, "1W");
  assert.equal(istDate(w[1].time), "2026-01-05"); // first Monday
  const m = Z.resample(days, "1M");
  assert.deepEqual(m.map((c) => istDate(c.time)), ["2026-01-01", "2026-02-01", "2026-03-01", "2026-04-01"]);
  const q = Z.resample(days, "3M");
  assert.deepEqual(q.map((c) => istDate(c.time)), ["2026-01-01", "2026-04-01"]);
});

test("trendOf reads higher highs and higher lows", () => {
  const rows = [];
  let p = 100;
  for (let i = 0; i < 40; i++) {
    const up = i % 6 < 4;
    const o = p;
    p += up ? 2 : -1.5;
    rows.push([o, Math.max(o, p) + 0.25, Math.min(o, p) - 0.25, p]);
  }
  assert.equal(Z.trendOf(bars(rows)).trend, "up");
  const down = rows.map(([o, h, l, c]) => [200 - o, 200 - l, 200 - h, 200 - c]);
  assert.equal(Z.trendOf(bars(down)).trend, "down");
});

test("MTFA returns No Setup when a frame has too few candles", () => {
  const r = Z.runMtfa("DIT", { htf: bars(DBR), itf: [], ltf: [] }, "buy");
  assert.equal(r.verdict, "No Setup");
  assert.match(r.reason, /Not enough 1D candles/);
});

test("MTFA finds a buy at a fresh lower-timeframe demand zone in an uptrend", () => {
  const { htf, itf, ltf } = require("./series.cjs").uptrendWithPullback();
  const r = Z.runMtfa("DIT", { htf, itf, ltf }, "both");
  assert.equal(r.side, "buy");
  assert.notEqual(r.verdict, "No Setup");
  assert.ok(r.levels.entry > r.levels.stop);
  assert.ok(r.levels.target > r.levels.entry);
  const text = Z.formatReport(r, "TEST");
  assert.match(text, /Preset: DIT \(1D → 75m → 15m\)/);
  assert.match(text, /Verdict: /);
});

test("scanCandles keeps the nearest zone within the distance limit", () => {
  const rows = DBR.concat([[113, 113.5, 102.5, 103]]); // 1.5% above proximal 101.5
  const near = Z.scanCandles(bars(rows.concat(Array(14).fill([103, 103.5, 102.6, 103.1]))), "demand", 3);
  assert.ok(near);
  assert.equal(near.pattern, "DBR");
  assert.ok(near.distancePct > 1.5 && near.distancePct < 1.7);
  assert.equal(Z.scanCandles(bars(rows.concat(Array(14).fill([103, 103.5, 102.6, 103.1]))), "demand", 1), null);
});

// ---------------------------------------------------------------- signals (twins of ZoneSignalsTest.kt)
{
  const g = require("../../app/src/test/resources/zones/golden.json");
  const toC = (a) => a.map((r) => ({ time: r[0], open: r[1], high: r[2], low: r[3], close: r[4], volume: r[5] }));
  const htf = toC(g.mtfaData.htf), itf = toC(g.mtfaData.itf), ltf = toC(g.mtfaData.ltf);
  const retest = ltf.concat([{ time: ltf[ltf.length - 1].time + 900000, open: 1456, high: 1456.5, low: 1450, close: 1451, volume: 1000 }]);
  const near = (a, b) => assert.ok(Math.abs(a - b) < 0.005, `${a} ≈ ${b}`);

  test("zone retest signal matches the Kotlin evaluator", () => {
    const s = Z.zoneRetestSignal([{ tf: "15m", preset: "DIT", frames: { htf, itf, ltf: retest } }], 1451.2);
    assert.ok(s);
    assert.equal(s.direction, "LONG");
    near(s.entry, 1451.42);
    near(s.stop, 1448.99429);
    near(s.t1, 1456.27142);
    near(s.t2, 1458.69713);
    assert.equal(s.confidence, "MEDIUM");
    assert.equal(Z.zoneRetestSignal([{ tf: "15m", preset: "DIT", frames: { htf, itf, ltf: retest } }], 1470), null);
    assert.equal(Z.zoneRetestSignal([{ tf: "15m", preset: "DIT", frames: { htf, itf, ltf } }], 1451.2), null);
  });

  test("MTFA setup signal matches the Kotlin evaluator", () => {
    const s = Z.mtfaSetupSignal([{ preset: "DIT", frames: { htf, itf, ltf } }], 1452);
    assert.ok(s);
    assert.equal(s.direction, "LONG");
    near(s.entry, 1451.42);
    near(s.t1, 1456.27142);
    assert.equal(s.rr, 2);
    assert.equal(Z.mtfaSetupSignal([{ preset: "DIT", frames: { htf, itf, ltf } }], 1471.3), null);
  });
}

test("MCX 75-minute bars start at 09:00 IST, NSE at 09:15", () => {
  const ist = (ms) => new Date(ms + 330 * 60000).toISOString().slice(11, 16);
  const t = Date.UTC(2026, 0, 5, 3, 30); // 09:00 IST
  const m15 = Array.from({ length: 10 }, (_, i) => ({ time: t + i * 15 * 60000, open: 1, high: 2, low: 0.5, close: 1.5 }));
  assert.deepEqual(Z.resample(m15, "75m", "MCX").map((c) => ist(c.time)), ["09:00", "10:15"]);
});

test("a 15:30 print joins the 14:15 75m bar and the 13:25 125m bar", () => {
  const ist = (ms) => new Date(ms + 330 * 60000).toISOString().slice(11, 16);
  const at = (h, m) => Date.UTC(2026, 0, 5, h - 5, m - 30); // IST → UTC
  const bars = [[14, 15], [14, 30], [14, 45], [15, 0], [15, 15], [15, 30]].map(([h, m], i) => ({ time: at(h, m), open: 1, high: 2 + i, low: 0.5, close: 1 + i }));
  const r75 = Z.resample(bars, "75m");
  assert.deepEqual(r75.map((c) => ist(c.time)), ["14:15"]);
  assert.equal(r75[0].close, 6);
  assert.deepEqual(Z.resample(bars, "125m").map((c) => ist(c.time)), ["13:25"]);
  assert.deepEqual(Z.resample(bars, "15m").map((c) => ist(c.time)).slice(-1), ["15:30"]); // 15m untouched
});
