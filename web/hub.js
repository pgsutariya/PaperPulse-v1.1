/*
 * Study hub page: calculators and planner (shared/calculators.js), the published Nifty 100
 * zone scan (scans/zones-latest.json) and the lessons (shared/learn/*.md via learn.js).
 */
(function () {
  "use strict";
  const C = window.PaperPulseCalc;
  const L = window.PaperPulseLearn;
  const $ = (id) => document.getElementById(id);
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const money = C.money;
  const pct = (v) => `${v.toFixed(2)}%`;
  const trim = (v) => String(Math.round(v * 100) / 100);

  // ---------------------------------------------------------------- tabs

  const TABS = ["calculators", "planner", "scan", "learn"];
  function showTab(name, push) {
    TABS.forEach((t) => {
      $(`hub-${t}`).hidden = t !== name;
      document.querySelector(`.hub-tab[data-hub="${t}"]`).setAttribute("aria-selected", String(t === name));
    });
    if (name === "scan") loadScan();
    if (name === "learn") loadLearn();
    if (push && location.hash.split("/")[0] !== `#${name}`) history.replaceState(null, "", `#${name}`);
  }
  document.querySelectorAll(".hub-tab").forEach((b) => b.addEventListener("click", () => showTab(b.dataset.hub, true)));

  // ---------------------------------------------------------------- calculators

  const row = (label, value, strong) => `<div class="row${strong ? " strong" : ""}"><span>${esc(label)}</span><span>${esc(value)}</span></div>`;
  const notes = (list) => (list || []).map((n) => `<div class="note">• ${esc(n)}</div>`).join("");

  /**
   * Each calculator: inputs (number fields), options (segmented choices), and run(values) →
   * HTML, or null while the inputs needed are still empty.
   */
  const CALCS = [
    {
      id: "position", title: "Position size", blurb: "Capital, risk %, entry and stop → shares to buy.",
      inputs: [["capital", "Capital (₹)", 500000], ["risk", "Risk per trade %", 1], ["entry", "Entry"], ["stop", "Stop loss"], ["lot", "Lot size", 1]],
      run: (v) => {
        if (v.entry == null || v.stop == null) return null;
        const r = C.positionSize({ capital: v.capital, riskPct: v.risk, entry: v.entry, stop: v.stop, lotSize: v.lot });
        if (!r.ok) return r;
        return row("Quantity", r.quantity, true) + row("Risk budget", money(r.riskBudget)) + row("Risk per share", money(r.riskPerShare)) +
          row("Loss if stopped", `${money(r.actualRisk)} (${pct(r.actualRiskPct)})`) + row("Capital required", `${money(r.capitalRequired)} (${pct(r.capitalUsedPct)})`) + notes(r.notes);
      }
    },
    {
      id: "rr", title: "Risk-reward", blurb: "Reward:risk, break-even win rate and 1R–3R targets.",
      options: [["direction", [["long", "Long"], ["short", "Short"]]]],
      inputs: [["entry", "Entry"], ["stop", "Stop"], ["target", "Target"]],
      run: (v) => {
        if (v.entry == null || v.stop == null || v.target == null) return null;
        const r = C.riskReward({ direction: v.direction, entry: v.entry, stop: v.stop, target: v.target });
        if (!r.ok) return r;
        return row("Reward : risk", `1 : ${r.ratio.toFixed(2)}`, true) + row("Break-even win rate", pct(r.breakEvenWinRate)) +
          row("Risk / reward per share", `${money(r.risk)} / ${money(r.reward)}`) + r.targets.map((t) => row(`${t.r}R target`, money(t.price))).join("");
      }
    },
    {
      id: "sl", title: "Stop loss & target", blurb: "From a zone's distal line, a percentage or an ATR multiple.",
      options: [["direction", [["long", "Long"], ["short", "Short"]]], ["method", [["zone", "Zone"], ["percent", "Percent"], ["atr", "ATR"]]]],
      inputs: [["entry", "Entry"], ["distal", "Distal line", null, "zone"], ["buffer", "Buffer %", 0.1, "zone"], ["pct", "Stop %", 2, "percent"], ["atr", "ATR", null, "atr"], ["mult", "ATR multiple", 1.5, "atr"]],
      run: (v) => {
        if (v.entry == null) return null;
        if (v.method === "zone" && v.distal == null) return null;
        if (v.method === "atr" && v.atr == null) return null;
        const r = C.stopLossTarget({ method: v.method, direction: v.direction, entry: v.entry, distal: v.distal, bufferPct: v.buffer, pct: v.pct, atr: v.atr, multiple: v.mult });
        if (!r.ok) return r;
        return row("Stop loss", money(r.stop), true) + row("Risk per share", `${money(r.risk)} (${pct(r.riskPct)})`) + r.targets.map((t) => row(`Target 1:${t.r}`, money(t.price))).join("");
      }
    },
    {
      id: "avg", title: "Stock average", blurb: "Average price of up to ten buys, and the shares needed to average down.",
      inputs: [["p1", "Buy 1 price"], ["q1", "Quantity"], ["p2", "Buy 2 price"], ["q2", "Quantity"], ["p3", "Buy 3 price"], ["q3", "Quantity"], ["market", "Market price"], ["target", "Target average"]],
      run: (v) => {
        const buys = [1, 2, 3].map((i) => ({ price: v[`p${i}`], quantity: v[`q${i}`] })).filter((b) => b.price != null && b.quantity != null);
        if (!buys.length) return null;
        const r = C.stockAverage({ buys, marketPrice: v.market, targetAverage: v.target });
        if (!r.ok) return r;
        let html = row("Average price", money(r.average), true) + row("Total shares", trim(r.quantity)) + row("Invested", money(r.invested));
        if (r.pnl != null) html += row("Unrealised P&L", `${money(r.pnl)} (${pct(r.pnlPct)})`);
        if (r.averaging) {
          html += r.averaging.possible
            ? row("Shares to buy at market", r.averaging.shares, true) + row("Cost", money(r.averaging.cost)) + row("New average", money(r.averaging.newAverage))
            : `<div class="err">${esc(r.averaging.reason)}</div>`;
        }
        return html;
      }
    },
    {
      id: "pivot", title: "Pivot points", blurb: "Classic, Fibonacci, Camarilla, Woodie and CPR from the previous high, low and close.",
      options: [["method", [["classic", "Classic"], ["fibonacci", "Fibonacci"], ["camarilla", "Camarilla"], ["woodie", "Woodie"], ["cpr", "CPR"]]]],
      inputs: [["high", "Prev high"], ["low", "Prev low"], ["close", "Prev close"]],
      run: (v) => {
        if (v.high == null || v.low == null || v.close == null) return null;
        const r = C.pivots({ high: v.high, low: v.low, close: v.close, method: v.method });
        if (!r.ok) return r;
        let html = r.levels.map((l) => row(l.name, money(l.price), l.name === "P" || l.name === "Pivot")).join("");
        if (r.cprWidthPct != null) html += row("CPR width", `${pct(r.cprWidthPct)}${r.cprWidthPct < 0.25 ? " (narrow)" : ""}`);
        return html;
      }
    },
    {
      id: "fib", title: "Fibonacci", blurb: "Retracements from 23.6% to 78.6%, extensions at 127.2% and 161.8%.",
      options: [["direction", [["up", "Up move"], ["down", "Down move"]]]],
      inputs: [["high", "Swing high"], ["low", "Swing low"]],
      run: (v) => {
        if (v.high == null || v.low == null) return null;
        const r = C.fibonacci({ swingHigh: v.high, swingLow: v.low, direction: v.direction });
        if (!r.ok) return r;
        return r.retracements.map((x) => row(`${trim(x.ratio * 100)}%`, money(x.price), x.ratio === 0.618)).join("") +
          r.extensions.map((x) => row(`${trim(x.ratio * 100)}% ext`, money(x.price))).join("");
      }
    },
    {
      id: "zone", title: "Zone score", blurb: "Rate a demand or supply zone out of 7.",
      options: [
        ["freshness", [["fresh", "Fresh"], ["once", "Tested once"], ["more", "2+ tests"]]],
        ["legOut", [["two", "2+ exciting"], ["oneGap", "1 + gap"], ["one", "1 exciting"]]],
        ["context", [["none", "No HTF zone"], ["partial", "Partly in HTF"], ["full", "Inside HTF"]]]
      ],
      inputs: [["bases", "Base candles (1–6)", 2]],
      run: (v) => {
        if (v.bases == null) return null;
        const r = C.zoneScore({ freshness: v.freshness, legOut: v.legOut, baseCount: Math.floor(v.bases), context: v.context });
        if (!r.ok) return r;
        return row("Score", `${trim(r.total)}/7 · grade ${r.grade}`, true) + row("Freshness", r.freshness) + row("Leg-out", r.legOut) + row("Time at base", r.base) + notes(r.notes);
      }
    }
  ];

  function buildCalc(spec, host) {
    const card = document.createElement("article");
    card.className = "calc";
    card.id = `calc-${spec.id}`;
    const state = {};
    (spec.options || []).forEach(([key, choices]) => { state[key] = choices[0][0]; });
    card.innerHTML = `<h2>${esc(spec.title)}</h2><p class="blurb">${esc(spec.blurb)}</p>`;
    (spec.options || []).forEach(([key, choices]) => {
      const seg = document.createElement("div");
      seg.className = "seg";
      seg.setAttribute("role", "group");
      choices.forEach(([value, label]) => {
        const b = document.createElement("button");
        b.type = "button";
        b.textContent = label;
        b.setAttribute("aria-pressed", String(state[key] === value));
        b.addEventListener("click", () => {
          state[key] = value;
          seg.querySelectorAll("button").forEach((x) => x.setAttribute("aria-pressed", String(x === b)));
          update();
        });
        seg.appendChild(b);
      });
      card.appendChild(seg);
    });
    const fields = document.createElement("div");
    fields.className = "calc-fields";
    spec.inputs.forEach(([key, label, def, onlyFor]) => {
      const lab = document.createElement("label");
      lab.dataset.only = onlyFor || "";
      lab.innerHTML = `${esc(label)}<input inputmode="decimal" autocomplete="off" data-key="${key}" value="${def == null ? "" : def}" />`;
      fields.appendChild(lab);
    });
    card.appendChild(fields);
    const out = document.createElement("div");
    out.className = "out";
    out.setAttribute("aria-live", "polite");
    card.appendChild(out);
    host.appendChild(card);

    function update() {
      fields.querySelectorAll("label").forEach((l) => { l.hidden = !!l.dataset.only && l.dataset.only !== state.method; });
      const v = Object.assign({}, state);
      fields.querySelectorAll("input").forEach((inp) => {
        const raw = inp.value.trim().replace(/,/g, "");
        v[inp.dataset.key] = raw === "" ? null : Number(raw);
      });
      const res = spec.run(v);
      if (res == null) out.innerHTML = "";
      else if (typeof res === "object" && res.ok === false) out.innerHTML = `<div class="err">${esc(res.error)}</div>`;
      else out.innerHTML = res;
    }
    fields.addEventListener("input", update);
    update();
  }

  function initCalculators() {
    const host = $("hub-calculators");
    const grid = document.createElement("div");
    grid.className = "hub-grid";
    host.appendChild(grid);
    CALCS.forEach((spec) => buildCalc(spec, grid));
    host.insertAdjacentHTML("beforeend", `<p class="hub-foot">Everything runs in this page; nothing you type is sent anywhere. Calculators are for study and planning, not investment advice. Learn the method in <a href="#learn/position-sizing">position sizing</a> and <a href="#learn/risk-reward-ratio">risk-reward</a>.</p>`);
  }

  // ---------------------------------------------------------------- planner

  function initPlanner() {
    const host = $("hub-planner");
    host.innerHTML = `
      <article class="calc planner">
        <h2>Alert planner</h2>
        <p class="blurb">Write down one setup with your own levels. The planner checks the arithmetic and lists the price alerts to set.</p>
        <div class="seg" id="planDir"><button type="button" data-v="long" aria-pressed="true">Long</button><button type="button" data-v="short" aria-pressed="false">Short</button></div>
        <div class="calc-fields">
          <label>Symbol<input id="planSymbol" autocomplete="off" placeholder="RELIANCE" style="font-family:inherit" /></label>
          <label>Entry<input id="planEntry" inputmode="decimal" /></label>
          <label>Stop loss<input id="planStop" inputmode="decimal" /></label>
          <label>Target<input id="planTarget" inputmode="decimal" /></label>
          <label>Risk budget ₹ (optional)<input id="planBudget" inputmode="decimal" /></label>
        </div>
        <div class="out" id="planOut" aria-live="polite"></div>
        <div class="hub-actions" id="planActions" hidden>
          <button type="button" class="btn btn-ghost btn-sm" id="planCopy">Copy plan</button>
          <button type="button" class="btn btn-ghost btn-sm" id="planDownload">Download plan (.txt)</button>
        </div>
      </article>
      <p class="hub-foot">Inputs stay in this browser tab. The planner does not choose stocks or place orders.</p>`;
    let direction = "long";
    let current = null;
    const num = (id) => { const s = $(id).value.trim().replace(/,/g, ""); return s === "" ? null : Number(s); };
    function update() {
      const entry = num("planEntry"), stop = num("planStop"), target = num("planTarget");
      const out = $("planOut");
      current = null;
      $("planActions").hidden = true;
      if (entry == null || stop == null || target == null) { out.innerHTML = ""; return; }
      const p = C.plan({ symbol: $("planSymbol").value, direction, entry, stop, target, budget: num("planBudget") });
      if (!p.ok) { out.innerHTML = `<div class="err">${esc(p.error)}</div>`; return; }
      current = p;
      let html = row("Reward : risk", `1 : ${p.ratio.toFixed(2)}`, true) + row("Risk per share", `${money(p.riskPerShare)} (${pct(p.stopPct)})`) +
        row("Reward per share", `${money(p.rewardPerShare)} (${pct(p.targetPct)})`);
      if (p.quantity != null) html += row("Quantity for budget", p.quantity, true) + row("Total risk / reward", `${money(p.totalRisk)} / ${money(p.totalReward)}`) + row("Capital required", money(p.capitalRequired));
      if (p.ratio < 2) html += notes(["Below 1:2: you need to win more than a third of trades just to break even."]);
      out.innerHTML = html;
      $("planActions").hidden = false;
    }
    host.addEventListener("input", update);
    $("planDir").querySelectorAll("button").forEach((b) => b.addEventListener("click", () => {
      direction = b.dataset.v;
      $("planDir").querySelectorAll("button").forEach((x) => x.setAttribute("aria-pressed", String(x === b)));
      update();
    }));
    $("planCopy").addEventListener("click", async () => {
      if (!current) return;
      try { await navigator.clipboard.writeText(C.planText(current)); $("planCopy").textContent = "Copied"; setTimeout(() => ($("planCopy").textContent = "Copy plan"), 1500); } catch (_) {}
    });
    $("planDownload").addEventListener("click", () => {
      if (!current) return;
      const a = document.createElement("a");
      a.href = URL.createObjectURL(new Blob([C.planText(current)], { type: "text/plain" }));
      a.download = `plan-${current.symbol || "setup"}.txt`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 1000);
    });
  }

  // ---------------------------------------------------------------- zone scan

  let scanDoc = null;
  let scanLoaded = false;
  let scanRunning = false;
  const scanView = { frame: "daily", kind: "demand", filter: "" };
  const LOCAL_SCAN = "paperpulse_zone_scan_browser_v1";
  const Angel = window.PaperPulseAngel;
  const Z = window.PaperPulseZones;

  function scanControls() {
    const can = Angel && Angel.connected();
    return `<div class="scan-bar">
      <button type="button" class="btn btn-primary btn-sm" id="scanRunBtn" ${can && !scanRunning ? "" : "disabled"}>${scanRunning ? "Scanning…" : "Run scan in this browser"}</button>
      <span class="scan-meta" id="scanProgress" style="margin:0">${can ? "Uses your Angel One session; about 3 minutes for 100 stocks." : "Log in to Angel One in the terminal's 🔗 Broker dialog to run the scan here."}</span>
    </div>`;
  }

  function bindScanControls() {
    const btn = $("scanRunBtn");
    if (btn) btn.addEventListener("click", runBrowserScan);
  }

  async function loadScan() {
    if (scanLoaded) return;
    scanLoaded = true;
    const host = $("hub-scan");
    host.innerHTML = `<div class="empty">Loading the latest scan…</div>`;
    let published = null;
    try {
      const res = await fetch("./scans/zones-latest.json", { cache: "no-cache" });
      if (res.ok) published = await res.json();
    } catch (_) {}
    let local = null;
    try { local = JSON.parse(localStorage.getItem(LOCAL_SCAN) || "null"); } catch (_) {}
    scanDoc = [published, local].filter(Boolean).sort((a, b) => Date.parse(b.generatedAt) - Date.parse(a.generatedAt))[0] || null;
    if (scanDoc) {
      renderScan();
    } else {
      host.innerHTML = `${scanControls()}<div class="empty"><b>No scan yet.</b><br />
        Run it here with your Angel One login, or in the PaperPulse app (Study hub → Zone scan).
        It is best run after the NSE close at 3:30 pm IST, when the daily candle is final.</div>`;
      bindScanControls();
    }
  }

  /** The same scan as tools/zones/scan.cjs, run in the page over the user's Angel One session. */
  async function runBrowserScan() {
    if (scanRunning || !Angel || !Angel.connected()) return;
    scanRunning = true;
    const progress = (msg) => { const el = $("scanProgress"); if (el) el.textContent = msg; };
    const btn = $("scanRunBtn");
    if (btn) { btn.disabled = true; btn.textContent = "Scanning…"; }
    try {
      const csv = await (await fetch("./shared/data/nifty100.csv")).text();
      const lines = csv.trim().split(/\r?\n/);
      const head = lines.shift().split(",");
      const iName = head.indexOf("Company Name"), iInd = head.indexOf("Industry"), iSym = head.indexOf("Symbol");
      const stocks = lines.map((l) => l.split(",")).map((r) => ({ name: r[iName], industry: r[iInd], symbol: r[iSym] })).filter((r) => r.symbol);
      const frames = { daily: { demand: [], supply: [] }, weekly: { demand: [], supply: [] }, monthly: { demand: [], supply: [] } };
      const failures = [];
      let scanned = 0;
      let lastDaily = 0;
      const r2 = (v) => Math.round(v * 100) / 100;
      for (let i = 0; i < stocks.length; i++) {
        const st = stocks[i];
        progress(`Loading ${st.symbol} (${i + 1}/${stocks.length})…`);
        let daily;
        try {
          daily = await Angel.dailyCandles("NSE", st.symbol);
        } catch (e) {
          failures.push(`${st.symbol}: ${e.message}`);
          if (!Angel.connected()) throw new Error("The Angel One session ended during the scan.");
          continue;
        }
        if (daily.length < 20) { failures.push(`${st.symbol}: too little history`); continue; }
        scanned++;
        lastDaily = Math.max(lastDaily, daily[daily.length - 1].time);
        for (const [key, tf] of [["daily", null], ["weekly", "1W"], ["monthly", "1M"]]) {
          const candles = tf ? Z.resample(daily, tf) : daily;
          for (const kind of ["demand", "supply"]) {
            const hit = Z.scanCandles(candles, kind, 3);
            if (!hit) continue;
            frames[key][kind].push({
              symbol: st.symbol, name: st.name, industry: st.industry, pattern: hit.pattern, context: hit.context,
              close: r2(hit.close), proximal: r2(hit.proximal), distal: r2(hit.distal), distancePct: r2(hit.distancePct),
              inside: hit.inside, score: hit.score, tests: hit.tests,
              zoneStart: new Date(hit.startTime + 330 * 60000).toISOString().slice(0, 10)
            });
          }
        }
      }
      if (scanned < stocks.length * 0.8) throw new Error(`Only ${scanned} of ${stocks.length} stocks loaded. ${failures[0] || ""}`);
      Object.values(frames).forEach((f) => ["demand", "supply"].forEach((k) =>
        f[k].sort((a, b) => (b.inside - a.inside) || a.distancePct - b.distancePct || b.score - a.score)));
      scanDoc = {
        generatedAt: new Date().toISOString(),
        asOf: lastDaily ? new Date(lastDaily + 330 * 60000).toISOString().slice(0, 10) : null,
        universe: { name: "Nifty 100", source: "Angel One daily candles in this browser", count: stocks.length, scanned },
        frames,
        failures
      };
      try { localStorage.setItem(LOCAL_SCAN, JSON.stringify(scanDoc)); } catch (_) {}
      scanRunning = false;
      renderScan();
    } catch (e) {
      scanRunning = false;
      progress(`Scan stopped: ${e.message}`);
      const b = $("scanRunBtn");
      if (b) { b.disabled = !Angel.connected(); b.textContent = "Run scan in this browser"; }
    }
  }

  function renderScan() {
    const host = $("hub-scan");
    const d = scanDoc;
    const seg = (key, choices) => `<div class="seg" data-key="${key}">${choices.map(([v, l]) => `<button type="button" data-v="${v}" aria-pressed="${scanView[key] === v}">${l}</button>`).join("")}</div>`;
    const list = ((d.frames[scanView.frame] || {})[scanView.kind] || [])
      .filter((r) => !scanView.filter || `${r.symbol} ${r.name} ${r.industry}`.toLowerCase().includes(scanView.filter.toLowerCase()));
    const demand = scanView.kind === "demand";
    const fmt = (v) => v.toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    host.innerHTML = `${scanControls()}
      <div class="scan-bar">
        ${seg("kind", [["demand", "Demand"], ["supply", "Supply"]])}
        ${seg("frame", [["daily", "Daily"], ["weekly", "Weekly"], ["monthly", "Monthly"]])}
        <input class="hub-input" id="scanFilter" placeholder="Filter by symbol, company or sector" value="${esc(scanView.filter)}" style="font-family:inherit;flex:1;min-width:200px" />
      </div>
      <div class="scan-meta">As of ${esc(d.asOf || "—")} close · ${d.universe.scanned}/${d.universe.count} ${esc(d.universe.name)} stocks scanned (${esc(d.universe.source || "")}) · ${list.length} near a ${scanView.frame} ${scanView.kind} zone · generated ${esc(new Date(d.generatedAt).toLocaleString("en-IN", { timeZone: "Asia/Kolkata" }))} IST</div>
      <div class="scan-wrap"><table class="scan-table">
        <thead><tr><th>Stock</th><th>Zone</th><th class="num">Close</th><th class="num">Proximal</th><th class="num">Distal</th><th class="num">Distance</th><th class="num">Score</th><th>Freshness</th></tr></thead>
        <tbody>${list.map((r) => `<tr>
          <td><b>${esc(r.symbol)}</b><span class="co">${esc(r.name || "")}</span></td>
          <td><span class="${demand ? "tag-d" : "tag-s"}">${esc(r.pattern)}</span> ${esc(r.context)}</td>
          <td class="num">${fmt(r.close)}</td><td class="num">${fmt(r.proximal)}</td><td class="num">${fmt(r.distal)}</td>
          <td class="num">${r.inside ? "Inside" : `${r.distancePct.toFixed(2)}%`}</td>
          <td class="num">${trim(r.score)}/7</td><td>${r.tests === 0 ? "Fresh" : "Tested once"}</td></tr>`).join("") || `<tr><td colspan="8">No stocks match.</td></tr>`}</tbody>
      </table></div>
      <p class="hub-foot">An automated study list from end-of-day candles: zones are marked body-to-wick and scored out of 7 (freshness 3, leg-out 2, base 2); a stock is listed when its close is inside or within 3% of its nearest fresh or once-tested zone. Not a recommendation; check live prices. <a href="#learn/zone-scan-method">How the scan works</a>.</p>`;
    bindScanControls();
    host.querySelectorAll(".seg").forEach((s) => s.querySelectorAll("button").forEach((b) => b.addEventListener("click", () => {
      scanView[s.dataset.key] = b.dataset.v;
      renderScan();
    })));
    const f = $("scanFilter");
    f.addEventListener("input", () => {
      scanView.filter = f.value;
      const pos = f.selectionStart;
      renderScan();
      const nf = $("scanFilter");
      nf.focus();
      nf.setSelectionRange(pos, pos);
    });
  }

  // ---------------------------------------------------------------- learn

  let learnIndex = null;

  async function loadLearn(slug) {
    const host = $("hub-learn");
    if (!learnIndex) {
      host.innerHTML = `<div class="empty">Loading lessons…</div>`;
      try {
        learnIndex = await (await fetch("./shared/learn/index.json")).json();
      } catch (_) {
        host.innerHTML = `<div class="empty">Could not load the lessons.</div>`;
        return;
      }
      host.innerHTML = `<div class="learn-layout"><nav class="learn-nav" id="learnNav" aria-label="Lessons"></nav><article class="lesson" id="lessonBody"></article></div>`;
      $("learnNav").innerHTML = learnIndex.sections.map((s) => `<h3>${esc(s.title)}</h3>${s.items.map((it) => `<a href="#learn/${esc(it.slug)}" data-lesson="${esc(it.slug)}">${esc(it.title)}</a>`).join("")}`).join("");
    }
    const first = learnIndex.sections[0].items[0].slug;
    const wanted = slug || (location.hash.startsWith("#learn/") ? location.hash.slice(7) : first);
    openLesson(wanted);
  }

  async function openLesson(slug) {
    const clean = String(slug).replace(/[^a-z0-9-]/gi, "");
    const body = $("lessonBody");
    if (!body) return;
    try {
      const res = await fetch(`./shared/learn/${clean}.md`);
      if (!res.ok) throw new Error();
      body.innerHTML = L.render(await res.text());
    } catch (_) {
      body.innerHTML = `<p>That lesson could not be found.</p>`;
    }
    document.querySelectorAll("#learnNav a").forEach((a) => (a.dataset.lesson === clean ? a.setAttribute("aria-current", "page") : a.removeAttribute("aria-current")));
    const title = body.querySelector("h1");
    if (title) document.title = `${title.textContent} · PaperPulse`;
    body.scrollIntoView({ block: "start" });
  }

  function route() {
    const h = location.hash.replace(/^#/, "");
    const [name, slug] = h.split("/");
    if (name === "learn") {
      showTab("learn", false);
      if (learnIndex) openLesson(slug || learnIndex.sections[0].items[0].slug);
    } else if (TABS.includes(name)) {
      showTab(name, false);
    } else {
      showTab("calculators", false);
    }
  }

  initCalculators();
  initPlanner();
  window.addEventListener("hashchange", route);
  route();
})();
