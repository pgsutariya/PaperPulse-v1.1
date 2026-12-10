/*
 * Multi-timeframe analysis dialog for the web app. The analysis itself is
 * PaperPulseZones.runMtfa (shared/zones.js); this file fetches the three timeframes, runs it
 * and shows the report. It only ever analyses real exchange history: if a timeframe cannot be
 * fetched it says so rather than falling back to the simulator's candles.
 */
(function () {
  "use strict";
  const Z = window.PaperPulseZones;
  const App = () => window.PaperPulseApp;
  if (!Z) return;

  const $ = (id) => document.getElementById(id);
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const fmt = (v) => (Number.isFinite(v) ? (v >= 1000 ? v.toFixed(1) : v.toFixed(2)) : "—");

  let preset = "DIT";
  let side = "both";
  let lastReport = null;
  let lastSymbol = "";
  let runSeq = 0;

  function chips(container, items, current, onPick) {
    container.innerHTML = "";
    items.forEach((it) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "mtfa-chip";
      b.setAttribute("role", "radio");
      b.setAttribute("aria-checked", String(it.value === current));
      b.textContent = it.label;
      b.addEventListener("click", () => {
        onPick(it.value);
        container.querySelectorAll(".mtfa-chip").forEach((x) => x.setAttribute("aria-checked", String(x === b)));
      });
      container.appendChild(b);
    });
  }

  function open() {
    const app = App();
    if (!app) return;
    const { symbol } = app.currentChart();
    $("mtfaModalTitle").textContent = `Multi-timeframe analysis · ${symbol}`;
    chips($("mtfaPresetChips"), Z.MTFA_PRESETS.map((p) => ({ value: p.id, label: `${p.id} · ${p.frames.join(" → ")}` })), preset, (v) => { preset = v; });
    chips($("mtfaSideChips"), [{ value: "buy", label: "Buy" }, { value: "short", label: "Short" }, { value: "both", label: "Both" }], side, (v) => { side = v; });
    if (lastSymbol !== symbol) {
      $("mtfaReport").hidden = true;
      $("mtfaStatus").textContent = "";
    }
    $("mtfaModalBackdrop").classList.add("open");
    $("mtfaModalBackdrop").setAttribute("aria-hidden", "false");
  }

  function close() {
    $("mtfaModalBackdrop").classList.remove("open");
    $("mtfaModalBackdrop").setAttribute("aria-hidden", "true");
  }

  async function run() {
    const app = App();
    if (!app) return;
    const { symbol } = app.currentChart();
    const p = Z.presetById(preset);
    const seq = ++runSeq;
    const status = $("mtfaStatus");
    status.classList.remove("error");
    status.textContent = `Loading ${p.frames.join(", ")} history for ${symbol}…`;
    $("mtfaRunBtn").disabled = true;
    $("mtfaReport").hidden = true;
    try {
      const lists = await Promise.all(p.frames.map((tf) => app.fetchHistory(symbol, tf).catch(() => null)));
      if (seq !== runSeq) return;
      const missing = p.frames.filter((_, i) => !lists[i]);
      if (missing.length) {
        status.classList.add("error");
        status.textContent = `Could not load ${missing.join(", ")} history for ${symbol}. The analysis needs real exchange candles; try again in a moment or pick another preset.`;
        return;
      }
      const report = Z.runMtfa(preset, { htf: lists[0], itf: lists[1], ltf: lists[2] }, side);
      lastReport = report;
      lastSymbol = symbol;
      status.textContent = "";
      render(report, symbol);
    } catch (e) {
      status.classList.add("error");
      status.textContent = `Analysis failed: ${e && e.message ? e.message : e}`;
    } finally {
      if (seq === runSeq) $("mtfaRunBtn").disabled = false;
    }
  }

  function render(r, symbol) {
    const box = $("mtfaReport");
    const cls = { Strong: "strong", Moderate: "moderate", Weak: "weak", "No Setup": "nosetup" }[r.verdict];
    const levels = r.levels
      ? `<div class="mtfa-levels">
          <div>Entry<b>${fmt(r.levels.entry)}</b></div>
          <div>Stop<b>${fmt(r.levels.stop)}</b></div>
          <div>Target<b>${fmt(r.levels.target)}</b></div>
          <div>Reward:risk<b>1:${r.levels.rr.toFixed(1)}</b></div>
        </div>`
      : "";
    const steps = r.steps.map((s) => `<li><span class="tag ${s.status.toLowerCase()}">${esc(s.status.toUpperCase())}</span><b>${esc(s.title)}:</b> ${esc(s.label)}<p>${esc(s.detail)}</p></li>`).join("");
    const warnings = r.warnings.length ? `<ul class="mtfa-warnings">${r.warnings.map((w) => `<li>${esc(w)}</li>`).join("")}</ul>` : "";
    const alt = r.alternate ? `<div class="mtfa-note">Other side (${r.alternate.side === "buy" ? "Buy" : "Short"}): ${esc(r.alternate.verdict)}. ${esc(r.alternate.reason)}</div>` : "";
    box.innerHTML = `
      <div class="mtfa-verdict"><strong class="${cls}">${esc(r.verdict)}</strong><span>${r.side === "buy" ? "Buy" : "Short"} · ${esc(r.preset)} (${esc(r.frames.join(" → "))})</span></div>
      <div>${esc(r.reason)}</div>
      ${levels}
      <ul class="mtfa-steps">${steps}</ul>
      ${warnings}
      ${alt}
      <div class="mtfa-note">Rule-based analysis for study, not a recommendation. Check live prices before acting.</div>
      <div class="mtfa-actions">
        <button type="button" class="btn btn-ghost btn-sm" id="mtfaCopyBtn">Copy report</button>
        <button type="button" class="btn btn-ghost btn-sm" id="mtfaExportBtn">Export report (.txt)</button>
      </div>`;
    box.hidden = false;
    $("mtfaCopyBtn").addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(Z.formatReport(r, symbol));
        App() && App().toast("MTFA report copied", "success");
      } catch (_) {
        App() && App().toast("Copy failed; use Export instead", "warn");
      }
    });
    $("mtfaExportBtn").addEventListener("click", () => {
      const blob = new Blob([Z.formatReport(r, symbol)], { type: "text/plain" });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = `mtfa-${symbol}-${r.preset}-${new Date(r.analysedAt).toISOString().slice(0, 10)}.txt`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 1000);
    });
  }

  document.addEventListener("DOMContentLoaded", wire);
  if (document.readyState !== "loading") wire();
  let wired = false;
  function wire() {
    if (wired) return;
    const btn = $("chartMtfaBtn");
    if (!btn) return;
    wired = true;
    btn.addEventListener("click", open);
    $("closeMtfaModal").addEventListener("click", close);
    $("mtfaRunBtn").addEventListener("click", run);
    $("mtfaModalBackdrop").addEventListener("click", (e) => {
      if (e.target === $("mtfaModalBackdrop")) close();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && $("mtfaModalBackdrop").classList.contains("open")) close();
    });
  }
})();
