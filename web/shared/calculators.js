/*
 * PaperPulse trading calculators: position size, risk-reward, stop loss and target, stock
 * average, pivot points, Fibonacci levels, zone score and the alert planner.
 *
 * Pure functions with no DOM, shared by the web hub (window.PaperPulseCalc), the Node tests
 * and, as a Kotlin twin, the app (domain/tools/TradingCalculators.kt). Every function
 * returns { ok: true, ... } or { ok: false, error } so the UI never has to guess.
 */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  if (root) root.PaperPulseCalc = api;
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  "use strict";

  const fin = (v) => typeof v === "number" && Number.isFinite(v);
  const pos = (v) => fin(v) && v > 0;
  const fail = (error) => ({ ok: false, error });

  /** Long trades need stop < entry < target; short trades the reverse. */
  function checkLevels(direction, entry, stop, target) {
    if (!pos(entry) || !pos(stop)) return "Enter a positive entry and stop loss.";
    if (target !== undefined && target !== null && !pos(target)) return "Enter a positive target.";
    const long = direction !== "short";
    if (long && stop >= entry) return "For a long trade the stop loss must be below the entry.";
    if (!long && stop <= entry) return "For a short trade the stop loss must be above the entry.";
    if (pos(target) && long && target <= entry) return "For a long trade the target must be above the entry.";
    if (pos(target) && !long && target >= entry) return "For a short trade the target must be below the entry.";
    return null;
  }

  /**
   * Shares (in whole lots) that keep a stopped-out loss within riskPct of capital, capped by
   * what the capital can buy.
   */
  function positionSize({ capital, riskPct, entry, stop, lotSize = 1 }) {
    if (!pos(capital)) return fail("Enter your trading capital.");
    if (!pos(riskPct) || riskPct > 100) return fail("Risk per trade must be between 0 and 100%.");
    if (!pos(entry) || !pos(stop) || entry === stop) return fail("Entry and stop loss must be different positive prices.");
    const lot = pos(lotSize) ? Math.floor(lotSize) : 1;
    const riskBudget = (capital * riskPct) / 100;
    const perShare = Math.abs(entry - stop);
    const byRisk = Math.floor(riskBudget / perShare / lot) * lot;
    const byCapital = Math.floor(capital / entry / lot) * lot;
    const quantity = Math.max(0, Math.min(byRisk, byCapital));
    const notes = [];
    if (byCapital < byRisk) notes.push("Capital, not risk, limits the size: the full risk budget would need more money than you have.");
    if (quantity === 0) notes.push("The stop is too wide for this risk budget to buy even one lot.");
    return {
      ok: true,
      riskBudget,
      riskPerShare: perShare,
      quantity,
      capitalRequired: quantity * entry,
      actualRisk: quantity * perShare,
      actualRiskPct: (quantity * perShare / capital) * 100,
      capitalUsedPct: (quantity * entry / capital) * 100,
      notes
    };
  }

  /** Reward-to-risk, break-even win rate and the 1R–3R ladder. */
  function riskReward({ direction = "long", entry, stop, target }) {
    const err = checkLevels(direction, entry, stop, target);
    if (err) return fail(err);
    if (!pos(target)) return fail("Enter a target.");
    const risk = Math.abs(entry - stop);
    const reward = Math.abs(target - entry);
    const ratio = reward / risk;
    const sign = direction === "short" ? -1 : 1;
    return {
      ok: true,
      risk,
      reward,
      ratio,
      breakEvenWinRate: (1 / (1 + ratio)) * 100,
      riskPct: (risk / entry) * 100,
      rewardPct: (reward / entry) * 100,
      targets: [1, 2, 3].map((r) => ({ r, price: entry + sign * r * risk }))
    };
  }

  /**
   * Stop loss from a zone (distal line plus a buffer), a percentage of entry, or an ATR
   * multiple, with 1R, 2R and 3R targets.
   */
  function stopLossTarget({ method, direction = "long", entry, distal, bufferPct = 0.1, pct, atr, multiple = 1.5 }) {
    if (!pos(entry)) return fail("Enter the entry price.");
    const long = direction !== "short";
    let stop;
    if (method === "zone") {
      if (!pos(distal)) return fail("Enter the zone's distal line.");
      if (long ? distal >= entry : distal <= entry) return fail(long ? "For a long trade the distal line must be below the entry." : "For a short trade the distal line must be above the entry.");
      const buf = (fin(bufferPct) && bufferPct >= 0 ? bufferPct : 0) / 100;
      stop = long ? distal * (1 - buf) : distal * (1 + buf);
    } else if (method === "percent") {
      if (!pos(pct) || pct >= 100) return fail("Enter a stop distance between 0 and 100%.");
      stop = long ? entry * (1 - pct / 100) : entry * (1 + pct / 100);
    } else if (method === "atr") {
      if (!pos(atr)) return fail("Enter the ATR value.");
      if (!pos(multiple)) return fail("Enter an ATR multiple.");
      stop = long ? entry - atr * multiple : entry + atr * multiple;
      if (stop <= 0) return fail("That ATR stop would be below zero.");
    } else {
      return fail("Choose zone, percentage or ATR.");
    }
    const risk = Math.abs(entry - stop);
    const sign = long ? 1 : -1;
    return {
      ok: true,
      stop,
      risk,
      riskPct: (risk / entry) * 100,
      targets: [1, 2, 3].map((r) => ({ r, price: entry + sign * r * risk }))
    };
  }

  /** Average price of up to ten buys, and the shares needed to pull the average to a target. */
  function stockAverage({ buys, marketPrice, targetAverage }) {
    const rows = (buys || []).filter((b) => b && pos(b.price) && pos(b.quantity));
    if (rows.length === 0) return fail("Add at least one buy with a price and quantity.");
    if (rows.length > 10) return fail("Up to ten buys.");
    const quantity = rows.reduce((s, b) => s + b.quantity, 0);
    const invested = rows.reduce((s, b) => s + b.price * b.quantity, 0);
    const average = invested / quantity;
    const out = { ok: true, quantity, invested, average };
    if (pos(marketPrice)) {
      out.marketValue = quantity * marketPrice;
      out.pnl = out.marketValue - invested;
      out.pnlPct = (out.pnl / invested) * 100;
    }
    if (pos(marketPrice) && pos(targetAverage)) {
      const between = (targetAverage - average) * (targetAverage - marketPrice) < 0;
      if (!between) {
        out.averaging = { possible: false, reason: "The target average must lie between your current average and the market price." };
      } else {
        const shares = Math.ceil((quantity * (average - targetAverage)) / (targetAverage - marketPrice));
        out.averaging = { possible: true, shares, cost: shares * marketPrice, newAverage: (invested + shares * marketPrice) / (quantity + shares) };
      }
    }
    return out;
  }

  /** Pivot levels from the previous session's high, low and close. */
  function pivots({ high, low, close, method = "classic" }) {
    if (!pos(high) || !pos(low) || !pos(close)) return fail("Enter the previous high, low and close.");
    if (high < low) return fail("High must be at or above low.");
    if (close > high || close < low) return fail("Close must lie between the high and the low.");
    const range = high - low;
    const levels = [];
    const add = (name, price) => levels.push({ name, price });
    if (method === "classic") {
      const p = (high + low + close) / 3;
      add("R3", high + 2 * (p - low)); add("R2", p + range); add("R1", 2 * p - low);
      add("P", p);
      add("S1", 2 * p - high); add("S2", p - range); add("S3", low - 2 * (high - p));
    } else if (method === "fibonacci") {
      const p = (high + low + close) / 3;
      add("R3", p + range); add("R2", p + 0.618 * range); add("R1", p + 0.382 * range);
      add("P", p);
      add("S1", p - 0.382 * range); add("S2", p - 0.618 * range); add("S3", p - range);
    } else if (method === "camarilla") {
      add("R4", close + (range * 1.1) / 2); add("R3", close + (range * 1.1) / 4);
      add("R2", close + (range * 1.1) / 6); add("R1", close + (range * 1.1) / 12);
      add("S1", close - (range * 1.1) / 12); add("S2", close - (range * 1.1) / 6);
      add("S3", close - (range * 1.1) / 4); add("S4", close - (range * 1.1) / 2);
    } else if (method === "woodie") {
      const p = (high + low + 2 * close) / 4;
      add("R2", p + range); add("R1", 2 * p - low);
      add("P", p);
      add("S1", 2 * p - high); add("S2", p - range);
    } else if (method === "cpr") {
      const p = (high + low + close) / 3;
      const bc = (high + low) / 2;
      const tc = 2 * p - bc;
      add("TC", Math.max(tc, bc)); add("Pivot", p); add("BC", Math.min(tc, bc));
      add("R1", 2 * p - low); add("S1", 2 * p - high);
      return { ok: true, method, levels, cprWidthPct: (Math.abs(tc - bc) / p) * 100 };
    } else {
      return fail("Unknown pivot method.");
    }
    return { ok: true, method, levels };
  }

  const RETRACEMENTS = [0.236, 0.382, 0.5, 0.618, 0.786];
  const EXTENSIONS = [1.272, 1.618];

  /**
   * Retracement and extension levels of a swing. direction "up" means price rose from the low
   * to the high (retracements are below the high); "down" the reverse.
   */
  function fibonacci({ swingHigh, swingLow, direction = "up" }) {
    if (!pos(swingHigh) || !pos(swingLow)) return fail("Enter the swing high and swing low.");
    if (swingHigh <= swingLow) return fail("The swing high must be above the swing low.");
    const range = swingHigh - swingLow;
    const up = direction !== "down";
    return {
      ok: true,
      range,
      retracements: RETRACEMENTS.map((r) => ({ ratio: r, price: up ? swingHigh - r * range : swingLow + r * range })),
      extensions: EXTENSIONS.map((e) => ({ ratio: e, price: up ? swingLow + e * range : swingHigh - e * range }))
    };
  }

  /**
   * Zone score out of 7 from three inputs, plus the higher-timeframe context as a note.
   * freshness "fresh" | "once" | "more"; legOut "two" | "oneGap" | "one"; baseCount 1..6;
   * context "full" | "partial" | "none".
   */
  function zoneScore({ freshness, legOut, baseCount, context = "none" }) {
    if (!["fresh", "once", "more"].includes(freshness)) return fail("Choose how often the zone was tested.");
    if (!["two", "oneGap", "one"].includes(legOut)) return fail("Choose the leg-out strength.");
    if (!fin(baseCount) || baseCount < 1) return fail("A zone has at least one base candle.");
    if (baseCount > 6) return fail("More than six base candles is not a zone.");
    const f = freshness === "fresh" ? 3 : freshness === "once" ? 1.5 : 0;
    const l = legOut === "one" ? 1 : 2;
    const b = baseCount <= 3 ? 2 : baseCount <= 5 ? 1 : 0;
    const total = f + l + b;
    const grade = total >= 6 ? "A" : total >= 4.5 ? "B" : total >= 3 ? "C" : "D";
    const notes = [];
    if (freshness === "more") notes.push("Tested twice or more: most of the waiting orders are likely used up.");
    if (context === "full") notes.push("Sits fully inside a higher-timeframe zone: it can rank above a higher score that stands alone.");
    if (context === "partial") notes.push("Partly overlaps a higher-timeframe zone.");
    return { ok: true, freshness: f, legOut: l, base: b, total, grade, notes };
  }

  /** The alert planner: per-share and total risk and reward for one setup. */
  function plan({ symbol = "", direction = "long", entry, stop, target, budget }) {
    const err = checkLevels(direction, entry, stop, target);
    if (err) return fail(err);
    if (!pos(target)) return fail("Enter a target.");
    const riskPerShare = Math.abs(entry - stop);
    const rewardPerShare = Math.abs(target - entry);
    const out = {
      ok: true,
      symbol: String(symbol).trim().toUpperCase(),
      direction: direction === "short" ? "short" : "long",
      entry, stop, target,
      riskPerShare,
      rewardPerShare,
      ratio: rewardPerShare / riskPerShare,
      stopPct: (riskPerShare / entry) * 100,
      targetPct: (rewardPerShare / entry) * 100
    };
    if (pos(budget)) {
      const qty = Math.floor(budget / riskPerShare);
      out.quantity = qty;
      out.totalRisk = qty * riskPerShare;
      out.totalReward = qty * rewardPerShare;
      out.capitalRequired = qty * entry;
    }
    return out;
  }

  const money = (v) => (fin(v)
    ? `${v < 0 ? "-" : ""}₹${Math.abs(v).toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
    : "—");

  /** Plain-text plan for copying or downloading. */
  function planText(p, when) {
    if (!p || !p.ok) return "";
    const lines = [
      `PaperPulse trade plan${p.symbol ? ` — ${p.symbol}` : ""}`,
      `Written: ${(when || new Date()).toISOString().slice(0, 16).replace("T", " ")} UTC`,
      `Direction: ${p.direction === "short" ? "Short" : "Long"}`,
      `Entry: ${money(p.entry)}`,
      `Stop loss: ${money(p.stop)} (${p.stopPct.toFixed(2)}% from entry)`,
      `Target: ${money(p.target)} (${p.targetPct.toFixed(2)}% from entry)`,
      `Risk per share: ${money(p.riskPerShare)} · Reward per share: ${money(p.rewardPerShare)}`,
      `Reward:risk: 1:${p.ratio.toFixed(2)}`
    ];
    if (fin(p.quantity)) {
      lines.push(`Quantity for the risk budget: ${p.quantity}`);
      lines.push(`Total risk: ${money(p.totalRisk)} · Total reward: ${money(p.totalReward)} · Capital: ${money(p.capitalRequired)}`);
    }
    lines.push("", "Price alerts to set:", `- Entry: price reaches ${money(p.entry)}`,
      `- Stop loss: price reaches ${money(p.stop)}`, `- Target: price reaches ${money(p.target)}`,
      "", "Your own levels; not a recommendation.");
    return lines.join("\n");
  }

  return { positionSize, riskReward, stopLossTarget, stockAverage, pivots, fibonacci, zoneScore, plan, planText, money };
});
