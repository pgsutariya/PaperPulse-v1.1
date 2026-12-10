/*
 * PaperPulse demand and supply zones, zone score, session-aligned resampling and
 * multi-timeframe analysis (MTFA).
 *
 * One file serves three callers: the web app (a classic <script>, exposed as
 * window.PaperPulseZones), the end-of-day scan (Node, via require) and the unit tests.
 * The Android app ports the same rules to Kotlin (domain/zones) and checks itself against
 * the fixtures in tools/zones/fixtures, so the two must change together.
 *
 * Candles are { time, open, high, low, close, volume? } in time order. `time` is epoch
 * milliseconds. Prices are plain numbers.
 *
 * The rules, in short:
 *  - A candle is a BASE candle when its body is at most half of its range, otherwise it
 *    is an exciting candle that moves up (green) or down (red).
 *  - A zone is an exciting leg-in candle, one to six base candles, and an exciting leg-out.
 *    Leg-in and leg-out colours give the pattern: DBR and RBR are demand, RBD and DBD supply.
 *    DBR and RBD are reversals, RBR and DBD continuations. A leg-in followed straight by an
 *    opposite leg-out, with no base, is WB (without base), also a reversal.
 *  - The leg-out must close beyond the leg-in and the base within three candles, or the
 *    area is only structure and not a zone.
 *  - Lines are body-to-wick: the proximal line at the base bodies' nearest edge, the distal
 *    line at the farthest wick of the base and the first leg-out candle.
 *  - A zone is tested each time a candle body comes back to the proximal line, and broken
 *    (dropped) when a candle closes beyond the distal line.
 *  - Score out of 7: freshness 3 / 1.5 / 0 (fresh, tested once, tested more), leg-out 2 (two
 *    or more exciting candles, or one plus a gap) or 1, base 2 (1 to 3 candles), 1 (4 or 5)
 *    or 0 (6).
 */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  if (root) root.PaperPulseZones = api;
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  "use strict";

  const MAX_BASE = 6;
  const CLOSING_WINDOW = 3;
  const MINUTE = 60 * 1000;
  const DAY = 24 * 60 * MINUTE;
  /** NSE and BSE open at 09:15 IST, which is 03:45 UTC. */
  const NSE_ANCHOR_UTC_MIN = 3 * 60 + 45;
  /** NSE's normal session ends at 15:30 IST, 10:00 UTC. */
  const NSE_CLOSE_UTC_MIN = 10 * 60;
  /** MCX opens at 09:00 IST, 03:30 UTC. */
  const MCX_ANCHOR_UTC_MIN = 3 * 60 + 30;
  const IST_OFFSET_MIN = 330;

  // ---------------------------------------------------------------- candles

  function classify(c) {
    const range = c.high - c.low;
    const body = Math.abs(c.close - c.open);
    if (!(range > 0) || body <= range * 0.5) return "base";
    return c.close > c.open ? "up" : "down";
  }

  const bodyTop = (c) => Math.max(c.open, c.close);
  const bodyBottom = (c) => Math.min(c.open, c.close);

  // ---------------------------------------------------------------- zones

  function freshnessPoints(tests) {
    if (tests <= 0) return 3;
    if (tests === 1) return 1.5;
    return 0;
  }

  function legOutPoints(legOutCount, gap) {
    return legOutCount >= 2 || gap ? 2 : 1;
  }

  function basePoints(baseCount) {
    if (baseCount <= 3) return 2; // a without-base zone (0) counts as the quickest decision
    if (baseCount <= 5) return 1;
    return 0;
  }

  /**
   * Score from plain inputs, for the zone score calculator.
   * freshness: "fresh" | "once" | "more"; legOut: "two" | "oneGap" | "one"; baseCount: 0..6+.
   */
  function scoreFromInputs(freshness, legOut, baseCount) {
    const f = freshness === "fresh" ? 3 : freshness === "once" ? 1.5 : 0;
    const l = legOut === "two" || legOut === "oneGap" ? 2 : 1;
    const b = basePoints(Math.max(0, Math.floor(baseCount)));
    return { freshness: f, legOut: l, base: b, total: f + l + b };
  }

  function gradeFor(total) {
    if (total >= 6) return "A";
    if (total >= 4.5) return "B";
    if (total >= 3) return "C";
    return "D";
  }

  function patternFor(legInDir, legOutDir) {
    if (legInDir === "down" && legOutDir === "up") return "DBR";
    if (legInDir === "up" && legOutDir === "up") return "RBR";
    if (legInDir === "up" && legOutDir === "down") return "RBD";
    return "DBD";
  }

  /**
   * Every demand and supply zone in [candles] that has not been broken, oldest first.
   * Options: maxTests (default 2) drops zones tested more often than that.
   */
  function detectZones(candles, options) {
    const opts = options || {};
    const maxTests = Number.isFinite(opts.maxTests) ? opts.maxTests : 2;
    const n = candles ? candles.length : 0;
    const zones = [];
    if (n < 3) return zones;
    const cls = candles.map(classify);
    const suffixMinClose = new Float64Array(n);
    const suffixMaxClose = new Float64Array(n);
    let runMin = Infinity;
    let runMax = -Infinity;
    for (let idx = n - 1; idx >= 0; idx--) {
      const cl = candles[idx].close;
      if (cl < runMin) runMin = cl;
      if (cl > runMax) runMax = cl;
      suffixMinClose[idx] = runMin;
      suffixMaxClose[idx] = runMax;
    }

    for (let i = 1; i < n; i++) {
      const legIn = i - 1;
      const legInDir = cls[legIn];
      if (legInDir === "base") continue;

      let k = i;
      while (k < n && cls[k] === "base" && k - i < MAX_BASE) k++;
      const baseCount = k - i;
      if (k >= n) continue; // still basing, or no leg-out yet
      const legOutDir = cls[k];
      if (legOutDir === "base") continue; // base longer than six candles

      let pattern;
      let baseStart;
      let baseEnd;
      if (baseCount === 0) {
        // Leg-in straight into an opposite leg-out: the turning candle is the base.
        if (legOutDir === legInDir) continue;
        pattern = "WB";
        baseStart = legIn;
        baseEnd = legIn;
      } else {
        pattern = patternFor(legInDir, legOutDir);
        baseStart = i;
        baseEnd = k - 1;
      }
      const demand = legOutDir === "up";

      let m = k;
      while (m < n && cls[m] === legOutDir) m++;
      const legOutEnd = m - 1;
      const legOutCount = m - k;

      let gap = false;
      for (let t = k; t <= legOutEnd; t++) {
        const prev = candles[t - 1];
        if (demand ? candles[t].low > prev.high : candles[t].high < prev.low) {
          gap = true;
          break;
        }
      }

      // Good closing: a leg-out candle closes beyond the leg-in and the base.
      let threshold = demand ? candles[legIn].high : candles[legIn].low;
      for (let b = baseStart; b <= baseEnd; b++) {
        threshold = demand ? Math.max(threshold, candles[b].high) : Math.min(threshold, candles[b].low);
      }
      let closed = false;
      for (let t = k; t < Math.min(n, k + CLOSING_WINDOW); t++) {
        if (demand ? candles[t].close > threshold : candles[t].close < threshold) {
          closed = true;
          break;
        }
      }
      if (!closed) continue;

      let proximal;
      let distal;
      if (pattern === "WB") {
        const a = candles[legIn];
        const b = candles[k];
        proximal = demand ? Math.max(bodyBottom(a), bodyBottom(b)) : Math.min(bodyTop(a), bodyTop(b));
        distal = demand ? Math.min(a.low, b.low) : Math.max(a.high, b.high);
      } else {
        proximal = demand ? -Infinity : Infinity;
        distal = demand ? candles[k].low : candles[k].high;
        for (let b = baseStart; b <= baseEnd; b++) {
          const c = candles[b];
          proximal = demand ? Math.max(proximal, bodyTop(c)) : Math.min(proximal, bodyBottom(c));
          distal = demand ? Math.min(distal, c.low) : Math.max(distal, c.high);
        }
      }
      if (!(demand ? proximal > distal : proximal < distal)) continue;

      const after = legOutEnd + 1;
      if (after < n && (demand ? suffixMinClose[after] < distal : suffixMaxClose[after] > distal)) continue;

      // Tests after the leg-out (broken zones already rejected in O(1) above).
      let tests = 0;
      let inside = false;
      let lastTestIndex = -1;
      for (let t = after; t < n; t++) {
        const c = candles[t];
        const touches = demand ? bodyBottom(c) <= proximal : bodyTop(c) >= proximal;
        if (!inside && touches) {
          tests++;
          if (tests > maxTests) break;
          inside = true;
          lastTestIndex = t;
        } else if (inside && (demand ? c.low > proximal : c.high < proximal)) {
          inside = false;
        }
      }
      if (tests > maxTests) continue;

      const score = {
        freshness: freshnessPoints(tests),
        legOut: legOutPoints(legOutCount, gap),
        base: basePoints(baseCount),
        total: 0
      };
      score.total = score.freshness + score.legOut + score.base;

      zones.push({
        id: `${demand ? "D" : "S"}${candles[baseStart].time}`,
        kind: demand ? "demand" : "supply",
        pattern: pattern,
        context: pattern === "RBR" || pattern === "DBD" ? "CONT" : "REV",
        proximal: proximal,
        distal: distal,
        legInIndex: legIn,
        baseStart: baseStart,
        baseEnd: baseEnd,
        legOutStart: k,
        legOutEnd: legOutEnd,
        baseCount: baseCount,
        legOutCount: legOutCount,
        gap: gap,
        tests: tests,
        lastTestIndex: lastTestIndex,
        fresh: tests === 0,
        score: score,
        grade: gradeFor(score.total),
        startTime: candles[baseStart].time
      });
    }
    return zones;
  }

  function zoneLabel(z) {
    const fresh = z.tests === 0 ? "FRESH" : `${z.tests}x`;
    return `${z.pattern} ${z.context} · ${formatScore(z.score.total)}/7 · ${fresh}`;
  }

  function formatScore(v) {
    return Number.isInteger(v) ? String(v) : v.toFixed(1);
  }

  /** Percent distance from [price] to the zone's proximal line; 0 when price is inside. */
  function distancePct(zone, price) {
    if (zone.kind === "demand") {
      if (price <= zone.proximal) return 0;
      return ((price - zone.proximal) / zone.proximal) * 100;
    }
    if (price >= zone.proximal) return 0;
    return ((zone.proximal - price) / zone.proximal) * 100;
  }

  function isInside(zone, price) {
    return zone.kind === "demand"
      ? price <= zone.proximal && price >= zone.distal
      : price >= zone.proximal && price <= zone.distal;
  }

  /**
   * Zones still on the correct side of [price]: demand at or below it, supply at or above,
   * nearest first. maxTests (default 1) keeps the fresh and once-tested ones.
   */
  function nearestZones(zones, price, kind, options) {
    const opts = options || {};
    const maxTests = Number.isFinite(opts.maxTests) ? opts.maxTests : 1;
    return zones
      .filter((z) => z.kind === kind && z.tests <= maxTests)
      .filter((z) => (kind === "demand" ? z.distal <= price : z.distal >= price))
      .map((z) => ({ zone: z, distance: distancePct(z, price) }))
      .sort((a, b) => a.distance - b.distance || b.zone.score.total - a.zone.score.total)
      .map((x) => x.zone);
  }

  /**
   * Entry at the proximal line, stop a little beyond the distal line, target at [rr] times
   * the risk. The buffer is 5% of the zone's height, and at least 0.05% of the entry.
   */
  function tradePlan(zone, rr) {
    const ratio = Number.isFinite(rr) && rr > 0 ? rr : 2;
    const height = Math.abs(zone.proximal - zone.distal);
    const entry = zone.proximal;
    const buffer = Math.max(height * 0.05, entry * 0.0005);
    const long = zone.kind === "demand";
    const stop = long ? zone.distal - buffer : zone.distal + buffer;
    const risk = Math.abs(entry - stop);
    const target = long ? entry + ratio * risk : entry - ratio * risk;
    return { side: long ? "BUY" : "SELL", entry: entry, stop: stop, target: target, risk: risk, rr: ratio };
  }

  // ---------------------------------------------------------------- resampling

  /**
   * Timeframes the engine understands, with their bar length in minutes. W, M and Q follow
   * the calendar (IST): weeks start on Monday, quarters in January, April, July and October.
   */
  const TIMEFRAMES = {
    "1m": 1, "3m": 3, "5m": 5, "15m": 15, "25m": 25, "30m": 30, "75m": 75, "125m": 125,
    "1H": 60, "4H": 240, "1D": "D", "1W": "W", "1M": "M", "3M": "Q"
  };

  /** Calendar date of [ms] in the session's zone: IST, or UTC for a 24x7 market. */
  function localParts(ms, offsetMin) {
    const d = new Date(ms + offsetMin * MINUTE);
    return { y: d.getUTCFullYear(), m: d.getUTCMonth(), d: d.getUTCDate(), dow: d.getUTCDay() };
  }

  function localMidnight(y, m, d, offsetMin) {
    return Date.UTC(y, m, d) - offsetMin * MINUTE;
  }

  /**
   * Start of the bar holding [ms]. Days, weeks, months and quarters follow the IST calendar,
   * or UTC for a 24x7 market. Intraday bars on a session market are anchored at that
   * day's open, so a 75-minute bar starts at 09:15, 10:30, 11:45, 13:00 and 14:15 and a
   * 125-minute bar at 09:15, 11:20 and 13:25, every day. Anchoring to the epoch instead
   * would drift by 15 or 65 minutes a day, because a day is not a whole number of bars.
   * session: "NSE" (default, 09:15 IST), "MCX" (09:00 IST) or "24x7" (crypto, 00:00 UTC).
   */
  function bucketStart(ms, tf, session) {
    const spec = TIMEFRAMES[tf];
    if (spec === undefined) throw new Error(`Unknown timeframe ${tf}`);
    if (spec === "D" || spec === "W" || spec === "M" || spec === "Q") {
      const off = session === "24x7" ? 0 : IST_OFFSET_MIN;
      const p = localParts(ms, off);
      if (spec === "D") return localMidnight(p.y, p.m, p.d, off);
      if (spec === "W") {
        const back = (p.dow + 6) % 7; // Monday = 0
        return localMidnight(p.y, p.m, p.d - back, off);
      }
      if (spec === "M") return localMidnight(p.y, p.m, 1, off);
      return localMidnight(p.y, p.m - (p.m % 3), 1, off);
    }
    const dur = spec * MINUTE;
    const dayStart = Math.floor(ms / DAY) * DAY;
    const anchorMin = session === "24x7" ? 0 : session === "MCX" ? MCX_ANCHOR_UTC_MIN : NSE_ANCHOR_UTC_MIN;
    const anchor = dayStart + anchorMin * MINUTE;
    let t = ms;
    // 75m and 125m bars end exactly at the 15:30 close, so a print stamped 15:30 (Angel One
    // sends one) belongs to the last bar of the session, not a sixth or fourth one.
    if ((session === undefined || session === "NSE") && (tf === "75m" || tf === "125m")) {
      const close = dayStart + NSE_CLOSE_UTC_MIN * MINUTE;
      if (t >= close) t = close - 1;
    }
    return anchor + Math.floor((t - anchor) / dur) * dur;
  }

  function resample(candles, tf, session) {
    const out = [];
    let cur = null;
    for (const c of candles) {
      const b = bucketStart(c.time, tf, session);
      if (!cur || cur.time !== b) {
        cur = { time: b, open: c.open, high: c.high, low: c.low, close: c.close, volume: c.volume || 0 };
        out.push(cur);
      } else {
        cur.high = Math.max(cur.high, c.high);
        cur.low = Math.min(cur.low, c.low);
        cur.close = c.close;
        cur.volume += c.volume || 0;
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- trend

  function ema(values, period) {
    const out = new Array(values.length).fill(null);
    if (values.length < period) return out;
    let sum = 0;
    for (let i = 0; i < period; i++) sum += values[i];
    let prev = sum / period;
    out[period - 1] = prev;
    const k = 2 / (period + 1);
    for (let i = period; i < values.length; i++) {
      prev = values[i] * k + prev * (1 - k);
      out[i] = prev;
    }
    return out;
  }

  /** Pivot highs and lows with [span] bars on each side. */
  function swings(candles, span) {
    const highs = [];
    const lows = [];
    for (let i = span; i < candles.length - span; i++) {
      let isHigh = true;
      let isLow = true;
      // Strictly beyond the bars before it, at least level with the bars after it, so a
      // flat double top still marks its first bar.
      for (let j = i - span; j <= i + span; j++) {
        if (j === i) continue;
        if (j < i ? candles[j].high >= candles[i].high : candles[j].high > candles[i].high) isHigh = false;
        if (j < i ? candles[j].low <= candles[i].low : candles[j].low < candles[i].low) isLow = false;
      }
      if (isHigh) highs.push({ index: i, price: candles[i].high });
      if (isLow) lows.push({ index: i, price: candles[i].low });
    }
    return { highs: highs, lows: lows };
  }

  /**
   * "up", "down" or "sideways", from the last two swing highs and lows: higher highs and
   * higher lows are an uptrend. Without two of each, the 20 and 50 EMAs decide.
   */
  function trendOf(candles) {
    const s = swings(candles, 2);
    if (s.highs.length >= 2 && s.lows.length >= 2) {
      const h2 = s.highs[s.highs.length - 1].price;
      const h1 = s.highs[s.highs.length - 2].price;
      const l2 = s.lows[s.lows.length - 1].price;
      const l1 = s.lows[s.lows.length - 2].price;
      const last = candles[candles.length - 1].close;
      if (h2 > h1 && l2 > l1 && last > l2) return { trend: "up", basis: "Higher highs and higher lows" };
      if (h2 < h1 && l2 < l1 && last < h2) return { trend: "down", basis: "Lower highs and lower lows" };
      return { trend: "sideways", basis: "Swings are mixed" };
    }
    const closes = candles.map((c) => c.close);
    const e20 = ema(closes, 20);
    const e50 = ema(closes, 50);
    const last = closes.length - 1;
    if (last < 0 || e20[last] == null || e50[last] == null) return { trend: "sideways", basis: "Too few candles to read a trend" };
    if (closes[last] > e50[last] && e20[last] > e50[last]) return { trend: "up", basis: "Price above a rising 20/50 EMA pair" };
    if (closes[last] < e50[last] && e20[last] < e50[last]) return { trend: "down", basis: "Price below a falling 20/50 EMA pair" };
    return { trend: "sideways", basis: "Price between the 20 and 50 EMAs" };
  }

  // ---------------------------------------------------------------- MTFA

  /** Higher timeframe for location, intermediate for trend, lower for the entry zone. */
  const MTFA_PRESETS = [
    { id: "HIT", name: "Hourly", frames: ["75m", "15m", "5m"] },
    { id: "DIT", name: "Daily", frames: ["1D", "75m", "15m"] },
    { id: "WIT", name: "Weekly", frames: ["1W", "1D", "75m"] },
    { id: "MIT", name: "Monthly", frames: ["1M", "1W", "1D"] },
    { id: "QIT", name: "Quarterly", frames: ["3M", "1M", "1W"] }
  ];

  const MIN_CANDLES = { htf: 12, itf: 30, ltf: 30 };

  function presetById(id) {
    return MTFA_PRESETS.find((p) => p.id === id) || null;
  }

  function overlapKind(inner, outers) {
    let partly = false;
    for (const o of outers) {
      const lo = Math.min(o.proximal, o.distal);
      const hi = Math.max(o.proximal, o.distal);
      const ilo = Math.min(inner.proximal, inner.distal);
      const ihi = Math.max(inner.proximal, inner.distal);
      if (ilo >= lo && ihi <= hi) return "Fully coinciding";
      if (ihi >= lo && ilo <= hi) partly = true;
    }
    return partly ? "Partly coinciding" : "Non-coinciding";
  }

  function locate(htfZones, price, wantKind) {
    const opposite = wantKind === "demand" ? "supply" : "demand";
    const own = nearestZones(htfZones, price, wantKind, { maxTests: 2 });
    const other = nearestZones(htfZones, price, opposite, { maxTests: 2 });
    const ownNear = own[0] || null;
    const otherNear = other[0] || null;
    const word = wantKind === "demand" ? "demand" : "supply";
    const otherWord = wantKind === "demand" ? "supply" : "demand";
    if (ownNear && (isInside(ownNear, price) || distancePct(ownNear, price) <= 1)) {
      return { status: "Pass", label: `In ${word}`, zone: ownNear, detail: `Price is at a ${ownNear.pattern} ${word} zone (${fmt(ownNear.distal)}–${fmt(ownNear.proximal)}).` };
    }
    if (otherNear && isInside(otherNear, price)) {
      return { status: "Fail", label: `In ${otherWord}`, zone: otherNear, detail: `Price is inside a ${otherNear.pattern} ${otherWord} zone (${fmt(otherNear.proximal)}–${fmt(otherNear.distal)}).` };
    }
    if (ownNear && (!otherNear || distancePct(ownNear, price) < distancePct(otherNear, price))) {
      return { status: "Pass", label: `From ${word}`, zone: ownNear, detail: `Nearest higher-timeframe zone is ${word} at ${fmt(ownNear.proximal)}, ${distancePct(ownNear, price).toFixed(1)}% away.` };
    }
    if (otherNear) {
      return { status: "Caution", label: `From ${otherWord}`, zone: otherNear, detail: `Nearest higher-timeframe zone is ${otherWord} at ${fmt(otherNear.proximal)}, ${distancePct(otherNear, price).toFixed(1)}% away.` };
    }
    return { status: "Caution", label: "No zone", zone: null, detail: "No fresh or tested higher-timeframe zone near price." };
  }

  function fmt(v) {
    if (!Number.isFinite(v)) return "—";
    return v >= 1000 ? v.toFixed(1) : v.toFixed(2);
  }

  /**
   * One side of an MTFA read. data = { htf, itf, ltf } candle arrays for the preset's three
   * frames; side "buy" or "short". Optional `cache` reuses zone/trend results across buy & short.
   */
  function analyseSide(preset, data, side, cache) {
    const kind = side === "buy" ? "demand" : "supply";
    const opposite = side === "buy" ? "supply" : "demand";
    const steps = [];
    const warnings = [];
    const [hName, iName, lName] = preset.frames;

    for (const [key, name] of [["htf", hName], ["itf", iName], ["ltf", lName]]) {
      const count = (data[key] || []).length;
      if (count < MIN_CANDLES[key]) {
        return noSetup(preset, side, `Not enough ${name} candles (${count} of ${MIN_CANDLES[key]} needed).`, steps);
      }
    }
    const price = data.ltf[data.ltf.length - 1].close;

    const htfZones = (cache && cache.htfZones) || detectZones(data.htf);
    if (cache) cache.htfZones = htfZones;
    const location = locate(htfZones, price, kind);
    steps.push({ title: `Location · ${hName}`, status: location.status, label: location.label, detail: location.detail });

    const t = (cache && cache.itfTrend) || trendOf(data.itf);
    if (cache) cache.itfTrend = t;
    const aligned = side === "buy" ? t.trend === "up" : t.trend === "down";
    const trendStatus = aligned ? "Pass" : t.trend === "sideways" ? "Caution" : "Fail";
    steps.push({ title: `Trend · ${iName}`, status: trendStatus, label: t.trend === "up" ? "Up" : t.trend === "down" ? "Down" : "Sideways", detail: t.basis + "." });

    const ltfZones = (cache && cache.ltfZones) || detectZones(data.ltf);
    if (cache) cache.ltfZones = ltfZones;
    const candidates = nearestZones(ltfZones, price, kind, { maxTests: 1 });
    const zone = candidates[0];
    if (!zone) {
      steps.push({ title: `Entry zone · ${lName}`, status: "Fail", label: "None", detail: `No fresh or once-tested ${kind} zone on ${lName} on the right side of price.` });
      return noSetup(preset, side, `No ${kind} zone on ${lName} to enter from.`, steps, price);
    }
    const itfZones = (cache && cache.itfZones) || detectZones(data.itf);
    if (cache) cache.itfZones = itfZones;
    const coinciding = overlapKind(zone, htfZones.concat(itfZones).filter((z) => z.kind === kind));
    steps.push({
      title: `Entry zone · ${lName}`,
      status: zone.score.total >= 5 ? "Pass" : zone.score.total >= 3.5 ? "Caution" : "Fail",
      label: `${zone.pattern} ${formatScore(zone.score.total)}/7`,
      detail: `${zone.pattern} ${zone.context} zone ${fmt(Math.min(zone.proximal, zone.distal))}–${fmt(Math.max(zone.proximal, zone.distal))}, ${zone.tests === 0 ? "fresh" : "tested once"}, ${coinciding.toLowerCase()} with a higher-timeframe zone.`
    });

    // Target path: the first opposing zone between entry and a 1:2 target caps the trade.
    const plan = tradePlan(zone, 2);
    const blockers = itfZones.concat(ltfZones)
      .filter((z) => z.kind === opposite)
      .filter((z) => (side === "buy"
        ? z.proximal > plan.entry && z.proximal < plan.target
        : z.proximal < plan.entry && z.proximal > plan.target))
      .sort((a, b) => (side === "buy" ? a.proximal - b.proximal : b.proximal - a.proximal));
    let target = plan.target;
    let rr = 2;
    if (blockers.length) {
      const cap = blockers[0].proximal;
      rr = Math.abs(cap - plan.entry) / plan.risk;
      target = cap;
      warnings.push(`Opposing ${opposite} zone at ${fmt(cap)} sits before the 1:2 target.`);
    }
    const pathStatus = rr >= 2 ? "Pass" : rr >= 1 ? "Caution" : "Fail";
    steps.push({ title: "Target path", status: pathStatus, label: `1:${rr.toFixed(1)}`, detail: rr >= 2 ? "Clear room to a 1:2 target." : `Only 1:${rr.toFixed(1)} before opposing structure.` });

    if (location.status === "Fail") warnings.push(`Higher timeframe shows ${location.label.toLowerCase()}.`);
    if (trendStatus === "Fail") warnings.push(`${iName} trend runs against a ${side === "buy" ? "buy" : "short"}.`);
    if (zone.tests > 0) warnings.push("Entry zone has been tested once.");
    const distance = distancePct(zone, price);
    if (distance > 5) warnings.push(`Entry is ${distance.toFixed(1)}% from price; the setup may never trigger.`);

    if (rr < 1) {
      return noSetup(preset, side, `Opposing ${opposite} zone at ${fmt(target)} leaves less than 1:1.`, steps, price, warnings);
    }

    let points = 0;
    points += location.status === "Pass" ? 2 : location.status === "Caution" ? 1 : 0;
    points += trendStatus === "Pass" ? 2 : trendStatus === "Caution" ? 1 : 0;
    points += zone.score.total >= 6 ? 2 : zone.score.total >= 4.5 ? 1 : 0;
    points += coinciding === "Non-coinciding" ? 0 : 1;
    points += rr >= 2 ? 1 : 0;

    let verdict;
    if (points >= 7 && location.status === "Pass" && trendStatus === "Pass") verdict = "Strong";
    else if (points >= 5 && location.status !== "Fail") verdict = "Moderate";
    else verdict = "Weak";

    const reason = {
      Strong: `${location.label} on ${hName}, ${t.trend} trend on ${iName} and a ${formatScore(zone.score.total)}/7 ${lName} zone line up.`,
      Moderate: `Most checks pass; read the cautions before planning.`,
      Weak: `Location, trend or zone quality is against this ${side === "buy" ? "buy" : "short"}.`
    }[verdict];

    return {
      preset: preset.id,
      frames: preset.frames,
      side: side,
      verdict: verdict,
      points: points,
      reason: reason,
      price: price,
      zone: zone,
      coinciding: coinciding,
      levels: { entry: plan.entry, stop: plan.stop, target: target, risk: plan.risk, rr: rr },
      steps: steps,
      warnings: warnings
    };
  }

  function noSetup(preset, side, reason, steps, price, warnings) {
    return {
      preset: preset.id,
      frames: preset.frames,
      side: side,
      verdict: "No Setup",
      points: -1,
      reason: reason,
      price: Number.isFinite(price) ? price : null,
      zone: null,
      coinciding: null,
      levels: null,
      steps: steps || [],
      warnings: warnings || []
    };
  }

  /**
   * Multi-timeframe analysis. side: "buy", "short" or "both"; with "both" the better side is
   * returned and the other is kept as `alternate`.
   */
  function runMtfa(presetId, data, side) {
    const preset = presetById(presetId);
    if (!preset) throw new Error(`Unknown MTFA preset ${presetId}`);
    const cache = {};
    if (side === "buy" || side === "short") return Object.assign(analyseSide(preset, data, side, cache), { analysedAt: Date.now() });
    const buy = analyseSide(preset, data, "buy", cache);
    const short = analyseSide(preset, data, "short", cache);
    const best = short.points > buy.points ? short : buy;
    const other = best === buy ? short : buy;
    return Object.assign({}, best, { alternate: other, analysedAt: Date.now() });
  }

  function formatReport(report, symbol) {
    const lines = [];
    const when = new Date(report.analysedAt || Date.now());
    lines.push(`PaperPulse MTFA report — ${symbol || ""}`.trim());
    lines.push(`Preset: ${report.preset} (${report.frames.join(" → ")})`);
    lines.push(`Analysed: ${when.toISOString()}`);
    lines.push(`Side: ${report.side === "buy" ? "Buy" : "Short"}`);
    lines.push(`Verdict: ${report.verdict}`);
    lines.push(`Reason: ${report.reason}`);
    if (report.price != null) lines.push(`Price at analysis: ${fmt(report.price)}`);
    if (report.levels) {
      const l = report.levels;
      lines.push("");
      lines.push(`Entry ${fmt(l.entry)} · Stop ${fmt(l.stop)} · Target ${fmt(l.target)} · Reward:risk 1:${l.rr.toFixed(1)}`);
    }
    lines.push("");
    lines.push("Steps");
    for (const s of report.steps) lines.push(`- [${s.status}] ${s.title}: ${s.label}. ${s.detail}`);
    if (report.warnings.length) {
      lines.push("");
      lines.push("Warnings");
      for (const w of report.warnings) lines.push(`- ${w}`);
    }
    if (report.alternate) {
      lines.push("");
      lines.push(`Other side (${report.alternate.side === "buy" ? "Buy" : "Short"}): ${report.alternate.verdict}. ${report.alternate.reason}`);
    }
    lines.push("");
    lines.push("Rule-based analysis for study, not a recommendation. Check live prices before acting.");
    return lines.join("\n");
  }

  // ---------------------------------------------------------------- scan

  /**
   * The single nearest qualifying zone of [kind] within [maxDistancePct] of the last close,
   * or null. Used by the end-of-day scan.
   */
  function scanCandles(candles, kind, maxDistancePct) {
    if (!candles || candles.length < 20) return null;
    const close = candles[candles.length - 1].close;
    const limit = Number.isFinite(maxDistancePct) ? maxDistancePct : 3;
    const zone = nearestZones(detectZones(candles, { maxTests: 1 }), close, kind, { maxTests: 1 })[0];
    if (!zone) return null;
    const distance = distancePct(zone, close);
    if (distance > limit) return null;
    return {
      kind: zone.kind,
      pattern: zone.pattern,
      context: zone.context,
      proximal: zone.proximal,
      distal: zone.distal,
      close: close,
      distancePct: distance,
      inside: isInside(zone, close),
      score: zone.score.total,
      tests: zone.tests,
      startTime: zone.startTime
    };
  }

  // ---------------------------------------------------------------- signals
  // JS twins of ZoneSignals.kt and evaluators/ZoneSignalEvaluators.kt.

  /** Zones the last candle has just retested (body at the proximal line), best first. */
  function latestRetests(candles, maxPriorTests) {
    const maxPrior = Number.isFinite(maxPriorTests) ? maxPriorTests : 1;
    if (!candles || candles.length < 10) return [];
    const last = candles.length - 1;
    return detectZones(candles, { maxTests: maxPrior + 1 })
      .filter((z) => z.lastTestIndex === last)
      .map((z) => {
        const prior = Math.max(0, z.tests - 1);
        return { zone: z, priorTests: prior, scoreBefore: freshnessPoints(prior) + z.score.legOut + z.score.base };
      })
      .sort((a, b) => b.scoreBefore - a.scoreBefore || b.zone.startTime - a.zone.startTime);
  }

  function stillTradeable(long, ltp, entry, stop, risk) {
    return long ? ltp > stop && ltp < entry + risk : ltp < stop && ltp > entry - risk;
  }

  const MIN_RETEST_SCORE = 5;

  /**
   * D/S Zone retest: plans = [{ tf, preset, frames: { htf, itf, ltf } }] in priority order.
   * Fires on the first retest of a zone that scored ≥ 5/7 fresh, when MTFA on the preset rates
   * that side Strong or Moderate and price is still between the stop and 1R past the entry.
   */
  function zoneRetestSignal(plans, ltp) {
    if (!(ltp > 0)) return null;
    for (const plan of plans) {
      const f = plan.frames;
      if (!f || !f.htf || !f.itf || !f.ltf) continue;
      const hit = latestRetests(f.ltf, 0).find((h) => h.scoreBefore >= MIN_RETEST_SCORE);
      if (!hit) continue;
      const z = hit.zone;
      const side = z.kind === "demand" ? "buy" : "short";
      const report = runMtfa(plan.preset, f, side);
      if (report.verdict !== "Strong" && report.verdict !== "Moderate") continue;
      const p = tradePlan(z, 2);
      const long = p.side === "BUY";
      if (!stillTradeable(long, ltp, p.entry, p.stop, p.risk)) continue;
      const sign = long ? 1 : -1;
      return {
        strategy: "DS_ZONE_RETEST",
        direction: long ? "LONG" : "SHORT",
        tf: plan.tf,
        preset: plan.preset,
        zoneStart: z.startTime,
        entry: p.entry,
        stop: p.stop,
        t1: p.entry + sign * 2 * p.risk,
        t2: p.entry + sign * 3 * p.risk,
        rr: 2,
        confidence: report.verdict === "Strong" && hit.scoreBefore >= 6 ? "HIGH" : "MEDIUM",
        reasons: [
          `First retest of a fresh ${z.pattern} ${z.context} ${z.kind} zone on ${plan.tf} (${formatScore(hit.scoreBefore)}/7 when fresh)`,
          `Zone ${fmt(Math.min(z.proximal, z.distal))}–${fmt(Math.max(z.proximal, z.distal))}; stop beyond the distal line`,
          `MTFA ${plan.preset}: ${report.verdict}`
        ].concat(report.steps.slice(0, 2).map((st) => `${st.title}: ${st.label}`))
      };
    }
    return null;
  }

  /**
   * MTFA setup: candidates = [{ preset, frames }]. Fires on a Strong read (either side) with
   * price still between the stop and 1R past the entry; the best-scoring preset wins.
   */
  function mtfaSetupSignal(candidates, ltp) {
    if (!(ltp > 0)) return null;
    let best = null;
    for (const c of candidates) {
      const f = c.frames;
      if (!f || !f.htf || !f.itf || !f.ltf) continue;
      const r = runMtfa(c.preset, f, "both");
      if (r.verdict !== "Strong" || !r.levels) continue;
      const long = r.side === "buy";
      if (!stillTradeable(long, ltp, r.levels.entry, r.levels.stop, r.levels.risk)) continue;
      if (!best || r.points > best.r.points) best = { preset: c.preset, r };
    }
    if (!best) return null;
    const r = best.r;
    const l = r.levels;
    const long = r.side === "buy";
    const sign = long ? 1 : -1;
    return {
      strategy: "MTFA_SETUP",
      direction: long ? "LONG" : "SHORT",
      tf: r.frames[2],
      preset: best.preset,
      zoneStart: r.zone.startTime,
      entry: l.entry,
      stop: l.stop,
      t1: l.target,
      t2: l.rr >= 2 ? l.entry + sign * 3 * l.risk : l.target,
      rr: l.rr,
      confidence: r.coinciding !== "Non-coinciding" && l.rr >= 2 ? "HIGH" : "MEDIUM",
      reasons: [`MTFA ${best.preset} (${r.frames.join(" → ")}): Strong ${long ? "buy" : "short"}`, r.reason]
        .concat(r.steps.map((st) => `${st.title}: ${st.label}`))
        .concat(r.warnings.slice(0, 2).map((w) => `Caution: ${w}`))
    };
  }

  return {
    latestRetests: latestRetests,
    zoneRetestSignal: zoneRetestSignal,
    mtfaSetupSignal: mtfaSetupSignal,
    classify: classify,
    detectZones: detectZones,
    zoneLabel: zoneLabel,
    formatScore: formatScore,
    distancePct: distancePct,
    isInside: isInside,
    nearestZones: nearestZones,
    tradePlan: tradePlan,
    scoreFromInputs: scoreFromInputs,
    gradeFor: gradeFor,
    TIMEFRAMES: TIMEFRAMES,
    bucketStart: bucketStart,
    resample: resample,
    trendOf: trendOf,
    MTFA_PRESETS: MTFA_PRESETS,
    presetById: presetById,
    runMtfa: runMtfa,
    formatReport: formatReport,
    scanCandles: scanCandles
  };
});
