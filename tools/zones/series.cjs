// Deterministic test series for the zone engine (shared by the Node tests and the Kotlin
// golden fixture). No randomness from the runtime: a small LCG drives every series.
"use strict";
const Z = require("../../web/shared/zones.js");

function lcg(seed) {
  let s = seed >>> 0;
  return () => {
    s = (Math.imul(s, 1664525) + 1013904223) >>> 0;
    return s / 4294967296;
  };
}

const IST_0915_UTC = Date.UTC(2026, 0, 5, 3, 45); // Monday 5 Jan 2026, 09:15 IST
const M15 = 15 * 60 * 1000;
const DAY = 24 * 60 * 60 * 1000;

/** 15-minute NSE session bars (25 a day, weekdays only) from a price path function. */
function sessionBars(days, step) {
  const out = [];
  let day = 0;
  let d = 0;
  while (day < days) {
    const dayStart = IST_0915_UTC + d * DAY;
    const dow = new Date(dayStart + 330 * 60000).getUTCDay();
    d++;
    if (dow === 0 || dow === 6) continue;
    for (let i = 0; i < 25; i++) out.push(step(dayStart + i * M15, out));
    day++;
  }
  return out;
}

function round(v) {
  return Math.round(v * 100) / 100;
}

/**
 * Sixty sessions of a rising market with pullbacks, ending with a clean DBR on 15 minutes
 * a little below the last price.
 */
function uptrendWithPullback() {
  const rnd = lcg(7);
  let price = 1000;
  let n = 0;
  const ltf = sessionBars(60, (time) => {
    n++;
    const phase = n % 120;
    const drift = phase < 80 ? 0.9 : -0.9;
    const o = price;
    const move = drift + (rnd() - 0.5) * 3;
    const c = o + move;
    const wick = 0.4 + rnd() * 1.2;
    price = c;
    return { time, open: round(o), high: round(Math.max(o, c) + wick), low: round(Math.min(o, c) - wick), close: round(c), volume: 1000 };
  });
  // Clean DBR at the end: drop, two base candles, two strong rally candles, then a drift.
  const last = ltf[ltf.length - 1];
  let t = last.time;
  const next = () => (t += M15);
  const p = last.close;
  const tail = [
    [p, p + 0.5, p - 12, p - 11.5],
    [p - 11.5, p - 10.5, p - 13, p - 11.8],
    [p - 11.8, p - 10.8, p - 12.8, p - 11.3],
    [p - 11.3, p - 2, p - 11.8, p - 2.5],
    [p - 2.5, p + 8, p - 3, p + 7.5],
    [p + 7.5, p + 9, p + 6.8, p + 8.2],
    [p + 8.2, p + 9.4, p + 7.4, p + 8.6]
  ];
  for (const [o, h, l, c] of tail) ltf.push({ time: next(), open: round(o), high: round(h), low: round(l), close: round(c), volume: 1000 });
  return { ltf, itf: Z.resample(ltf, "75m"), htf: Z.resample(ltf, "1D") };
}

/** A sideways random walk with both demand and supply zones. */
function randomWalk(seed, days) {
  const rnd = lcg(seed);
  let price = 500;
  return sessionBars(days, (time) => {
    const o = price;
    const big = rnd() < 0.25;
    const c = o + (rnd() - 0.5) * (big ? 9 : 2.5);
    const wick = 0.2 + rnd() * 1.5;
    price = c;
    return { time, open: round(o), high: round(Math.max(o, c) + wick), low: round(Math.min(o, c) - wick), close: round(c), volume: 500 };
  });
}

module.exports = { lcg, uptrendWithPullback, randomWalk };
