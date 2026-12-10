/*
 * PaperPulse chart engine adapters.
 *
 * chart.html speaks one command language, window.PaperPulse (setCandles, addPriceLine,
 * setLineOverlays, setMarkers, setTheme, ...), whichever library draws the chart. TradingView
 * Lightweight Charts is implemented inline in chart.html. Every other engine is an adapter here:
 * it receives the same commands and translates them into its own library's API, so the Android
 * host and the web app drive all of them identically and switching engine is a URL parameter.
 *
 * An adapter implements as much of the command set as its library can honour and ignores the
 * rest; what each one supports is listed in ENGINE_CAPABILITIES so the UI can say so. Callbacks go
 * back through host.emit with the same names Lightweight Charts uses: onCrosshairMove,
 * onChartClick, onVisibleRangeChanged.
 *
 * Times arrive as UTC epoch seconds. Every engine is told the exchange time zone, so an NSE bar at
 * 09:15 IST is labelled 09:15, not 03:45.
 */
(function () {
  "use strict";

  const registry = Object.create(null);

  const THEMES = {
    dark: {
      background: "#0B1220", text: "#CBD5E1", grid: "#1E293B", border: "#1E293B",
      up: "#26A69A", down: "#EF5350", area: "#38BDF8", crosshair: "rgba(148,163,184,0.6)",
      watermark: "rgba(148,163,184,0.12)"
    },
    light: {
      background: "#F8FAFC", text: "#334155", grid: "#E2E8F0", border: "#E2E8F0",
      up: "#0F9D82", down: "#E02F3F", area: "#0284C7", crosshair: "rgba(71,85,105,0.6)",
      watermark: "rgba(71,85,105,0.12)"
    }
  };

  /** What each engine can draw. "partial" means it is drawn, but more simply than on the default. */
  const ENGINE_CAPABILITIES = {
    klinecharts: { priceLines: true, zones: true, lineOverlays: true, markers: true, logScale: true, indicators: true, drawingTools: true, styles: ["candles", "hollow", "area", "line"] },
    openalgo: { priceLines: true, zones: false, lineOverlays: true, markers: true, logScale: true, styles: ["candles", "hollow", "area", "line"] },
    echarts: { priceLines: true, zones: true, lineOverlays: true, markers: true, logScale: true, styles: ["candles", "hollow", "area", "line"] },
    uplot: { priceLines: true, zones: true, lineOverlays: true, markers: true, logScale: true, styles: ["candles", "hollow", "area", "line"] }
  };

  // ---------------------------------------------------------------------------------------------
  // Shared helpers
  // ---------------------------------------------------------------------------------------------

  function parse(arg, fallback) {
    if (arg == null) return fallback;
    if (typeof arg !== "string") return arg;
    try { return JSON.parse(arg); } catch (_) { return fallback; }
  }

  function rgba(hex, alpha) {
    if (typeof hex !== "string") return "rgba(56,189,248," + alpha + ")";
    if (hex.startsWith("rgb")) return hex;
    let h = hex.replace("#", "");
    if (h.length === 3) h = h[0] + h[0] + h[1] + h[1] + h[2] + h[2];
    if (h.length !== 6) return hex;
    return "rgba(" + parseInt(h.slice(0, 2), 16) + "," + parseInt(h.slice(2, 4), 16) + "," +
      parseInt(h.slice(4, 6), 16) + "," + alpha + ")";
  }

  const fmtCache = new Map();
  function fmt(tz, opts) {
    const key = tz + JSON.stringify(opts);
    let f = fmtCache.get(key);
    if (!f) {
      try { f = new Intl.DateTimeFormat("en-GB", Object.assign({ timeZone: tz }, opts)); }
      catch (_) { f = new Intl.DateTimeFormat("en-GB", opts); }
      fmtCache.set(key, f);
    }
    return f;
  }
  function timeLabel(tz, sec) {
    return fmt(tz, { hour: "2-digit", minute: "2-digit", hour12: false }).format(new Date(sec * 1000));
  }
  function dateLabel(tz, sec) {
    return fmt(tz, { day: "2-digit", month: "short" }).format(new Date(sec * 1000));
  }
  function fullLabel(tz, sec) {
    return dateLabel(tz, sec) + " " + timeLabel(tz, sec);
  }

  function cleanCandles(items) {
    return (Array.isArray(items) ? items : []).filter(function (c) {
      return c && Number.isFinite(c.time) && Number.isFinite(c.open) && Number.isFinite(c.high) &&
        Number.isFinite(c.low) && Number.isFinite(c.close);
    }).sort(function (a, b) { return a.time - b.time; });
  }

  /** State every adapter keeps, so a command arriving at any time can be re-applied on redraw. */
  function newState() {
    return {
      candles: [],
      byTime: new Map(),
      sma: [],
      volume: [],
      renkoBull: [],
      renkoBear: [],
      visibility: { sma20: true, volume: true, renko: false },
      priceLines: new Map(),
      zones: new Map(),
      lines: [],
      markers: [],
      theme: "dark",
      style: "candles",
      tz: "Asia/Kolkata",
      log: false,
      magnet: false,
      watermark: ""
    };
  }

  function indexCandles(s, items) {
    s.candles = cleanCandles(items);
    s.byTime = new Map();
    s.candles.forEach(function (c, i) { s.byTime.set(c.time, i); });
  }

  function lastCandle(s) {
    return s.candles.length ? s.candles[s.candles.length - 1] : null;
  }

  function emitBar(host, bar, hovering) {
    if (!bar) return;
    host.emit("onCrosshairMove", bar.time, bar.open, bar.high, bar.low, bar.close, bar.volume || 0, hovering);
  }

  /** Index of the bar nearest [time]; overlays may carry times that are not bar times. */
  function nearestIndex(s, time) {
    const exact = s.byTime.get(time);
    if (exact != null) return exact;
    const c = s.candles;
    if (!c.length) return -1;
    let lo = 0, hi = c.length - 1;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (c[mid].time < time) lo = mid + 1; else hi = mid;
    }
    if (lo > 0 && time - c[lo - 1].time <= c[lo].time - time) return lo - 1;
    return lo;
  }

  /** A per-point series as an array aligned to the candles, nulls where it has no value. */
  function alignPoints(s, points) {
    const out = new Array(s.candles.length).fill(null);
    (points || []).forEach(function (p) {
      if (!p || !Number.isFinite(p.time) || !Number.isFinite(p.value)) return;
      const i = s.byTime.has(p.time) ? s.byTime.get(p.time) : nearestIndex(s, p.time);
      if (i >= 0) out[i] = p.value;
    });
    return out;
  }

  /**
   * Whether an overlay marks gaps of its own (points with no value). A two-point trendline has
   * none: its points are sparse only because they fall on two bars far apart, and must be joined.
   * A stop line that exists per trade has explicit null points between trades, which must stay gaps.
   */
  function hasExplicitGaps(points) {
    return (points || []).some(function (p) { return p && Number.isFinite(p.time) && !Number.isFinite(p.value); });
  }

  /** Axis label for bar [i]: the date where a new day starts, the time otherwise. */
  function barAxisLabel(s, i) {
    const c = s.candles[i];
    if (!c) return "";
    const prev = s.candles[i - 1];
    if (!prev || dateLabel(s.tz, prev.time) !== dateLabel(s.tz, c.time)) return dateLabel(s.tz, c.time);
    return timeLabel(s.tz, c.time);
  }

  /**
   * The command set every adapter answers. Commands that only record state call [redraw]; the
   * engine-specific part is what redraw does. Adapters override the commands they can do better
   * incrementally.
   */
  function baseCommands(s, redraw) {
    return {
      setCandles: function (json) { indexCandles(s, parse(json, [])); redraw("data"); },
      setSMA20: function (json) { s.sma = parse(json, []) || []; redraw("overlays"); },
      setVolume: function (json) { s.volume = parse(json, []) || []; redraw("data"); },
      setRenkoTrail: function (bull, bear) {
        s.renkoBull = parse(bull, []) || [];
        s.renkoBear = parse(bear, []) || [];
        redraw("overlays");
      },
      setSeriesVisibility: function (json) {
        const v = parse(json, {}) || {};
        ["sma20", "volume", "renko"].forEach(function (k) { if (typeof v[k] === "boolean") s.visibility[k] = v[k]; });
        redraw("data");
      },
      addPriceLine: function (id, price, color, title, lineStyle, lineWidth) {
        if (!Number.isFinite(price)) return;
        s.priceLines.set(String(id), {
          price: price, color: color || "#F59E0B", title: title || "",
          dashed: lineStyle !== 0, width: Number.isFinite(lineWidth) && lineWidth > 0 ? lineWidth : 1
        });
        redraw("overlays");
      },
      addZoneBox: function (id, high, low, startTime, endTime, color, label) {
        if (!Number.isFinite(high) || !Number.isFinite(low) || !Number.isFinite(startTime)) return;
        s.zones.set(String(id), {
          high: Math.max(high, low), low: Math.min(high, low), start: startTime,
          end: Number.isFinite(endTime) && endTime > 0 ? endTime : null, color: color || "#2962FF", label: label || ""
        });
        redraw("overlays");
      },
      setLineOverlays: function (json) {
        s.lines = (parse(json, []) || []).filter(function (l) { return l && Array.isArray(l.points); });
        redraw("overlays");
      },
      setMarkers: function (json) {
        s.markers = (parse(json, []) || []).filter(function (m) { return m && Number.isFinite(m.time); });
        redraw("overlays");
      },
      clearOverlays: function () { s.priceLines.clear(); s.zones.clear(); redraw("overlays"); },
      setTheme: function (name) { s.theme = name === "light" ? "light" : "dark"; redraw("appearance"); },
      setChartStyle: function (style) {
        s.style = ["hollow", "area", "line"].indexOf(style) >= 0 ? style : "candles";
        redraw("appearance");
      },
      setLogScale: function (on) { s.log = !!on; redraw("appearance"); },
      setMagnet: function (on) { s.magnet = !!on; redraw("appearance"); },
      setTimeZone: function (tz) { if (typeof tz === "string" && tz) s.tz = tz; redraw("appearance"); },
      setWatermark: function (text) { s.watermark = typeof text === "string" ? text : ""; redraw("appearance"); },
      fitContent: function () { redraw("fit"); },
      setVisibleRange: function () { /* engines below fit or keep their own zoom */ }
    };
  }

  /** Batches redraw requests to one per animation frame, remembering the strongest reason. */
  function frameScheduler(fn) {
    let pending = null;
    const order = { appearance: 4, data: 3, overlays: 2, fit: 1 };
    return function (reason) {
      if (pending && order[pending] >= order[reason]) return;
      const first = pending == null;
      pending = reason;
      if (!first) return;
      requestAnimationFrame(function () {
        const r = pending;
        pending = null;
        try { fn(r); } catch (e) { console.warn("PaperPulse engine redraw failed:", e && e.message ? e.message : e); }
      });
    };
  }

  // ---------------------------------------------------------------------------------------------
  // Apache ECharts
  // ---------------------------------------------------------------------------------------------
  registry.echarts = function (el, host) {
    const E = window.echarts;
    if (!E || typeof E.init !== "function") throw new Error("ECharts did not load");
    const s = newState();
    const chart = E.init(el, null, { renderer: "canvas" });
    let zoom = null; // {start, end} the user chose; null follows the latest bars

    chart.on("datazoom", function () {
      const dz = chart.getOption().dataZoom;
      if (dz && dz[0]) zoom = { start: dz[0].start, end: dz[0].end };
    });

    function defaultZoom() {
      const n = s.candles.length;
      if (n <= 120) return { start: 0, end: 100 };
      return { start: 100 - (120 / n) * 100, end: 100 };
    }

    const render = frameScheduler(function (reason) {
      if (reason === "fit") zoom = { start: 0, end: 100 };
      const t = THEMES[s.theme];
      const n = s.candles.length;
      if (n === 0) return;
      if ((chart.getWidth() < 2 || chart.getHeight() < 2) && el.clientWidth > 1 && el.clientHeight > 1) {
        chart.resize();
      }
      const cats = s.candles.map(function (c) { return c.time; });
      const asLine = s.style === "area" || s.style === "line";
      const showVol = s.visibility.volume && s.volume.length > 0;

      const priceSeries = asLine ? {
        type: "line", name: "Price", data: s.candles.map(function (c) { return c.close; }), showSymbol: false,
        lineStyle: { color: t.area, width: 2 }, itemStyle: { color: t.area },
        areaStyle: s.style === "area" ? { color: rgba(t.area, 0.18) } : undefined
      } : {
        type: "candlestick", name: "Price",
        data: s.candles.map(function (c) { return [c.open, c.close, c.low, c.high]; }),
        itemStyle: {
          color: s.style === "hollow" ? "rgba(0,0,0,0)" : t.up, color0: t.down,
          borderColor: t.up, borderColor0: t.down
        }
      };
      priceSeries.markLine = {
        symbol: "none", silent: true, animation: false,
        data: Array.from(s.priceLines.values()).map(function (p) {
          return {
            yAxis: p.price,
            lineStyle: { color: p.color, width: p.width, type: p.dashed ? "dashed" : "solid" },
            label: { formatter: p.title || String(p.price), position: "insideEndTop", color: p.color, fontSize: 10 }
          };
        })
      };
      priceSeries.markArea = {
        silent: true,
        data: Array.from(s.zones.values()).map(function (z) {
          return [
            {
              xAxis: Math.max(0, nearestIndex(s, z.start)), yAxis: z.high,
              itemStyle: { color: rgba(z.color, 0.16), borderColor: z.color, borderWidth: 1 },
              label: { show: !!z.label, formatter: z.label, position: "insideTopLeft", color: z.color, fontSize: 10 }
            },
            { xAxis: z.end ? Math.max(0, nearestIndex(s, z.end)) : Math.max(0, n - 1), yAxis: z.low }
          ];
        })
      };
      priceSeries.markPoint = {
        animation: false,
        data: s.markers.map(function (m) {
          const i = nearestIndex(s, m.time);
          if (i < 0) return null;
          const bar = s.candles[i];
          const below = m.position === "belowBar";
          const y = Number.isFinite(m.price) ? m.price : (below ? bar.low : bar.high);
          return {
            coord: [i, y],
            symbol: m.shape === "circle" ? "circle" : (m.shape === "arrowDown" ? "triangle" : "triangle"),
            symbolRotate: m.shape === "arrowDown" ? 180 : 0,
            symbolSize: 9,
            itemStyle: { color: m.color },
            label: { show: !!m.text, formatter: m.text, position: below ? "bottom" : "top", color: m.color, fontSize: 10 }
          };
        }).filter(Boolean)
      };

      const series = [priceSeries];
      if (s.visibility.sma20 && s.sma.length) {
        series.push({
          type: "line", name: "SMA 20", data: alignPoints(s, s.sma), showSymbol: false, connectNulls: false,
          lineStyle: { color: "#FACC15", width: 1.5 }, silent: true
        });
      }
      if (s.visibility.renko) {
        [["Renko bull", s.renkoBull, "#00E676"], ["Renko bear", s.renkoBear, "#FF5252"]].forEach(function (r) {
          if (r[1].length) {
            series.push({ type: "line", name: r[0], data: alignPoints(s, r[1]), showSymbol: false, connectNulls: false, lineStyle: { color: r[2], width: 2 }, silent: true });
          }
        });
      }
      s.lines.forEach(function (l) {
        series.push({
          type: "line", name: l.id, data: alignPoints(s, l.points), showSymbol: false, silent: true,
          connectNulls: !hasExplicitGaps(l.points),
          lineStyle: { color: l.color || "#38BDF8", width: l.width || 2, type: l.style === 2 ? "dashed" : "solid" }
        });
      });
      if (showVol) {
        const vol = alignPoints(s, s.volume);
        const colors = new Array(n).fill(rgba(t.up, 0.45));
        s.volume.forEach(function (v) {
          const i = s.byTime.get(v.time);
          if (i != null && v.color) colors[i] = v.color;
        });
        series.push({
          type: "bar", name: "Volume", xAxisIndex: 1, yAxisIndex: 1, silent: true,
          data: vol.map(function (v, i) { return { value: v, itemStyle: { color: colors[i] } }; })
        });
      }

      const z = zoom || defaultZoom();
      const axisLabel = {
        color: t.text, fontSize: 10, hideOverlap: true,
        formatter: function (v, i) { return barAxisLabel(s, i); }
      };
      chart.setOption({
        animation: false,
        backgroundColor: t.background,
        textStyle: { color: t.text },
        grid: showVol
          ? [{ left: 8, right: 64, top: 12, bottom: "28%" }, { left: 8, right: 64, height: "16%", bottom: 28 }]
          : [{ left: 8, right: 64, top: 12, bottom: 28 }],
        xAxis: [
          { type: "category", data: cats, boundaryGap: true, axisLine: { lineStyle: { color: t.border } }, axisLabel: axisLabel, axisTick: { show: false } }
        ].concat(showVol ? [{ type: "category", gridIndex: 1, data: cats, axisLabel: { show: false }, axisTick: { show: false }, axisLine: { show: false } }] : []),
        yAxis: [
          {
            type: s.log && s.candles.every(function (c) { return c.low > 0; }) ? "log" : "value", scale: true, position: "right",
            axisLine: { show: false }, axisLabel: { color: t.text, fontSize: 10 },
            splitLine: { lineStyle: { color: t.grid } }
          }
        ].concat(showVol ? [{ type: "value", gridIndex: 1, scale: true, axisLabel: { show: false }, splitLine: { show: false } }] : []),
        dataZoom: [{ type: "inside", xAxisIndex: showVol ? [0, 1] : [0], start: z.start, end: z.end }],
        tooltip: { trigger: "axis", showContent: false, axisPointer: { type: "cross", snap: s.magnet, lineStyle: { color: t.crosshair } } },
        axisPointer: { link: [{ xAxisIndex: "all" }], label: { backgroundColor: "#475569" } },
        graphic: s.watermark ? [{
          type: "text", left: "center", top: "middle", silent: true,
          style: { text: s.watermark, fill: t.watermark, fontSize: 22, fontWeight: 600 }
        }] : [],
        series: series
      }, { notMerge: true });
    });

    chart.on("updateAxisPointer", function (e) {
      const info = e && e.axesInfo && e.axesInfo[0];
      const i = info ? Number(info.value) : NaN;
      if (Number.isFinite(i) && s.candles[i]) emitBar(host, s.candles[i], true);
    });
    chart.on("globalout", function () { emitBar(host, lastCandle(s), false); });
    chart.getZr().on("click", function (e) {
      const px = [e.offsetX, e.offsetY];
      if (!chart.containPixel({ gridIndex: 0 }, px)) return;
      const v = chart.convertFromPixel({ gridIndex: 0 }, px);
      const i = Math.max(0, Math.min(s.candles.length - 1, Math.round(v[0])));
      const bar = s.candles[i];
      host.emit("onChartClick", e.offsetX, e.offsetY, Number(v[1]), bar ? bar.time : 0);
    });
    if (typeof ResizeObserver !== "undefined") new ResizeObserver(function () { chart.resize(); }).observe(el);

    const cmds = baseCommands(s, render);
    const setCandles = cmds.setCandles;
    cmds.setCandles = function (json) { setCandles(json); emitBar(host, lastCandle(s), false); };
    return cmds;
  };

  // ---------------------------------------------------------------------------------------------
  // uPlot
  // ---------------------------------------------------------------------------------------------
  registry.uplot = function (el, host) {
    const U = window.uPlot;
    if (typeof U !== "function") throw new Error("uPlot did not load");
    const s = newState();
    let plot = null;
    let userZoom = null; // {min, max} once the user zooms; cleared by fitContent

    function draw(u) {
      const t = THEMES[s.theme];
      const ctx = u.ctx;
      const dpr = window.devicePixelRatio || 1;
      const xs = u.data[0];
      const left = u.bbox.left, top = u.bbox.top, w = u.bbox.width, h = u.bbox.height;
      ctx.save();
      ctx.beginPath();
      ctx.rect(left, top, w, h);
      ctx.clip();

      const i0 = u.series[0].idxs ? u.series[0].idxs[0] : 0;
      const i1 = u.series[0].idxs ? u.series[0].idxs[1] : xs.length - 1;
      const visible = Math.max(1, i1 - i0 + 1);
      const barW = Math.max(1, Math.min(16 * dpr, (w / visible) * 0.65));

      // Zones under everything else.
      s.zones.forEach(function (z) {
        const x1 = u.valToPos(Math.max(0, nearestIndex(s, z.start)), "x", true);
        const x2 = z.end ? u.valToPos(Math.max(0, nearestIndex(s, z.end)), "x", true) : left + w;
        const y1 = u.valToPos(z.high, "y", true), y2 = u.valToPos(z.low, "y", true);
        ctx.fillStyle = rgba(z.color, 0.16);
        ctx.strokeStyle = z.color;
        ctx.lineWidth = dpr;
        ctx.fillRect(x1, y1, x2 - x1, y2 - y1);
        ctx.strokeRect(x1, y1, x2 - x1, y2 - y1);
        if (z.label) {
          ctx.fillStyle = z.color;
          ctx.font = (10 * dpr) + "px sans-serif";
          ctx.fillText(z.label, x1 + 4 * dpr, y1 + 12 * dpr);
        }
      });

      // Volume along the bottom fifth.
      if (s.visibility.volume && s.volume.length) {
        let maxV = 0;
        for (let i = i0; i <= i1; i++) {
          const c = s.candles[i];
          if (c && c.volume > maxV) maxV = c.volume;
        }
        if (maxV > 0) {
          for (let i = i0; i <= i1; i++) {
            const c = s.candles[i];
            if (!c) continue;
            const x = u.valToPos(i, "x", true);
            const vh = (c.volume / maxV) * h * 0.2;
            ctx.fillStyle = rgba(c.close >= c.open ? t.up : t.down, 0.4);
            ctx.fillRect(x - barW / 2, top + h - vh, barW, vh);
          }
        }
      }

      // Candles, unless the price is drawn as a line.
      if (s.style !== "area" && s.style !== "line") {
        for (let i = i0; i <= i1; i++) {
          const c = s.candles[i];
          if (!c) continue;
          const x = u.valToPos(i, "x", true);
          const yo = u.valToPos(c.open, "y", true), yc = u.valToPos(c.close, "y", true);
          const yh = u.valToPos(c.high, "y", true), yl = u.valToPos(c.low, "y", true);
          const color = c.close >= c.open ? t.up : t.down;
          ctx.strokeStyle = color;
          ctx.lineWidth = dpr;
          ctx.beginPath();
          ctx.moveTo(Math.round(x) + 0.5, yh);
          ctx.lineTo(Math.round(x) + 0.5, yl);
          ctx.stroke();
          const bodyTop = Math.min(yo, yc), bodyH = Math.max(dpr, Math.abs(yc - yo));
          if (s.style === "hollow" && c.close >= c.open) {
            ctx.fillStyle = t.background;
            ctx.fillRect(x - barW / 2, bodyTop, barW, bodyH);
            ctx.strokeRect(x - barW / 2, bodyTop, barW, bodyH);
          } else {
            ctx.fillStyle = color;
            ctx.fillRect(x - barW / 2, bodyTop, barW, bodyH);
          }
        }
      }

      // Price lines with a title at the left.
      s.priceLines.forEach(function (p) {
        const y = Math.round(u.valToPos(p.price, "y", true)) + 0.5;
        ctx.strokeStyle = p.color;
        ctx.lineWidth = p.width * dpr;
        ctx.setLineDash(p.dashed ? [6 * dpr, 5 * dpr] : []);
        ctx.beginPath();
        ctx.moveTo(left, y);
        ctx.lineTo(left + w, y);
        ctx.stroke();
        ctx.setLineDash([]);
        if (p.title) {
          ctx.fillStyle = p.color;
          ctx.font = (10 * dpr) + "px sans-serif";
          ctx.fillText(p.title, left + 4 * dpr, y - 3 * dpr);
        }
      });

      // Markers.
      s.markers.forEach(function (m) {
        const i = nearestIndex(s, m.time);
        if (i < i0 || i > i1) return;
        const bar = s.candles[i];
        const below = m.position === "belowBar";
        const price = Number.isFinite(m.price) ? m.price : (below ? bar.low : bar.high);
        const x = u.valToPos(i, "x", true);
        const y = u.valToPos(price, "y", true) + (Number.isFinite(m.price) ? 0 : (below ? 8 * dpr : -8 * dpr));
        ctx.fillStyle = m.color || "#2962FF";
        ctx.beginPath();
        if (m.shape === "arrowUp" || m.shape === "arrowDown") {
          const d = m.shape === "arrowUp" ? -1 : 1;
          ctx.moveTo(x, y + d * 5 * dpr);
          ctx.lineTo(x - 5 * dpr, y - d * 4 * dpr);
          ctx.lineTo(x + 5 * dpr, y - d * 4 * dpr);
        } else {
          ctx.arc(x, y, 4 * dpr, 0, Math.PI * 2);
        }
        ctx.fill();
        if (m.text) {
          ctx.font = (10 * dpr) + "px sans-serif";
          ctx.fillText(m.text, x + 6 * dpr, y + (below ? 12 : -6) * dpr);
        }
      });

      // Watermark.
      if (s.watermark) {
        ctx.fillStyle = t.watermark;
        ctx.font = "600 " + (22 * dpr) + "px sans-serif";
        ctx.textAlign = "center";
        ctx.fillText(s.watermark, left + w / 2, top + h / 2);
        ctx.textAlign = "left";
      }
      ctx.restore();
    }

    const render = frameScheduler(function (reason) {
      if (reason === "fit") userZoom = null;
      const t = THEMES[s.theme];
      el.style.background = t.background;
      if (!s.candles.length) return;
      const rectCheck = el.getBoundingClientRect();
      if (rectCheck.width < 2 || rectCheck.height < 2) return;
      // x is the bar index, not the bar's time. A trading chart spaces bars evenly; on a real time
      // axis every night and weekend becomes an empty stretch with indicator lines drawn straight
      // across it. Axis labels and the crosshair map the index back to the bar's time.
      const xs = s.candles.map(function (_, i) { return i; });
      const asLine = s.style === "area" || s.style === "line";

      // Series 1 carries the price range so the y scale fits the candles; it is drawn only as a line.
      const data = [xs, s.candles.map(function (c) { return c.close; })];
      const series = [
        {},
        {
          label: "Price", stroke: asLine ? t.area : "rgba(0,0,0,0)", width: asLine ? 2 : 0,
          fill: s.style === "area" ? rgba(t.area, 0.18) : undefined, points: { show: false }
        }
      ];
      // Highs and lows as invisible series, so autoscaling includes the wicks.
      data.push(s.candles.map(function (c) { return c.high; }));
      series.push({ stroke: "rgba(0,0,0,0)", width: 0, points: { show: false } });
      data.push(s.candles.map(function (c) { return c.low; }));
      series.push({ stroke: "rgba(0,0,0,0)", width: 0, points: { show: false } });
      if (s.visibility.sma20 && s.sma.length) {
        data.push(alignPoints(s, s.sma));
        series.push({ label: "SMA 20", stroke: "#FACC15", width: 1.5, points: { show: false } });
      }
      if (s.visibility.renko) {
        [[s.renkoBull, "#00E676"], [s.renkoBear, "#FF5252"]].forEach(function (r) {
          if (r[0].length) { data.push(alignPoints(s, r[0])); series.push({ stroke: r[1], width: 2, points: { show: false } }); }
        });
      }
      s.lines.forEach(function (l) {
        data.push(alignPoints(s, l.points));
        series.push({
          stroke: l.color || "#38BDF8", width: l.width || 2, dash: l.style === 2 ? [6, 5] : undefined,
          points: { show: false }, spanGaps: !hasExplicitGaps(l.points)
        });
      });

      const rect = el.getBoundingClientRect();
      const opts = {
        width: Math.max(50, Math.floor(rect.width)),
        height: Math.max(50, Math.floor(rect.height)),
        legend: { show: false },
        cursor: { drag: { x: true, y: false, setScale: true }, points: { show: false } },
        scales: {
          x: { time: false, min: userZoom ? userZoom.min : undefined, max: userZoom ? userZoom.max : undefined },
          y: { distr: s.log && s.candles.every(function (c) { return c.low > 0; }) ? 3 : 1 }
        },
        axes: [
          {
            stroke: t.text, grid: { show: false }, ticks: { stroke: t.border },
            values: function (u, splits) {
              return splits.map(function (v) { return Number.isInteger(v) ? barAxisLabel(s, v) : ""; });
            }
          },
          { side: 1, stroke: t.text, grid: { stroke: t.grid, width: 1 }, ticks: { stroke: t.border }, size: 64 }
        ],
        series: series,
        hooks: {
          draw: [draw],
          setScale: [function (u, key) {
            if (key === "x" && u.status === 1 && u.select.width > 0) userZoom = { min: u.scales.x.min, max: u.scales.x.max };
          }],
          setCursor: [function (u) {
            const i = u.cursor.idx;
            if (i == null || !s.candles[i]) emitBar(host, lastCandle(s), false);
            else emitBar(host, s.candles[i], true);
          }]
        }
      };
      if (plot) plot.destroy();
      plot = new U(opts, data, el);
      plot.over.addEventListener("click", function (e) {
        const price = plot.posToVal(e.offsetY, "y");
        const i = plot.posToIdx(e.offsetX);
        const bar = s.candles[i];
        host.emit("onChartClick", e.offsetX, e.offsetY, price, bar ? bar.time : 0);
      });
      plot.over.addEventListener("dblclick", function () { userZoom = null; render("fit"); });
    });

    if (typeof ResizeObserver !== "undefined") {
      new ResizeObserver(function () {
        const r = el.getBoundingClientRect();
        if (r.width < 2 || r.height < 2) return;
        if (!plot) {
          if (s.candles.length) render("data");
          return;
        }
        plot.setSize({ width: Math.max(50, Math.floor(r.width)), height: Math.max(50, Math.floor(r.height)) });
      }).observe(el);
    }

    const cmds = baseCommands(s, render);
    const setCandles = cmds.setCandles;
    cmds.setCandles = function (json) { setCandles(json); emitBar(host, lastCandle(s), false); };
    return cmds;
  };

  // ---------------------------------------------------------------------------------------------
  // KLineCharts (v10) — Advanced mode with built-in multi-pane Indicator Picker,
  // Interactive Draggable Drawing Toolbar, and OHLC + Indicator Legend
  // ---------------------------------------------------------------------------------------------
  registry.klinecharts = function (el, host) {
    const K = window.klinecharts;
    if (!K || typeof K.init !== "function") throw new Error("KLineCharts did not load");
    const s = newState();

    // Non-interactive rectangle overlay for app-supplied pattern/liquidity zone boxes.
    if (!registry.klinecharts.zoneRegistered && typeof K.registerOverlay === "function") {
      K.registerOverlay({
        name: "ppZone",
        totalStep: 3,
        needDefaultPointFigure: false,
        needDefaultXAxisFigure: false,
        needDefaultYAxisFigure: false,
        createPointFigures: function (args) {
          const c = args.coordinates;
          if (!c || c.length < 2) return [];
          const ext = args.overlay.extendData || {};
          const right = ext.toRightEdge ? args.bounding.width : c[1].x;
          return [
            {
              type: "rect",
              attrs: { x: c[0].x, y: Math.min(c[0].y, c[1].y), width: right - c[0].x, height: Math.abs(c[1].y - c[0].y) },
              styles: { style: "stroke_fill", color: rgba(ext.color || "#2962FF", 0.16), borderColor: ext.color || "#2962FF", borderSize: 1 }
            },
            ext.label ? {
              type: "text", ignoreEvent: true,
              attrs: { x: c[0].x + 4, y: Math.min(c[0].y, c[1].y) + 4, text: ext.label, baseline: "top" },
              styles: { color: ext.color || "#2962FF", backgroundColor: "transparent", size: 10 }
            } : null
          ].filter(Boolean);
        }
      });
      // Interactive draggable 2-point shaded rectangle for the user drawing toolbar.
      K.registerOverlay({
        name: "ppRect",
        totalStep: 3,
        needDefaultPointFigure: true,
        needDefaultXAxisFigure: true,
        needDefaultYAxisFigure: true,
        createPointFigures: function (args) {
          const c = args.coordinates;
          if (!c || c.length < 2) return [];
          const x = Math.min(c[0].x, c[1].x);
          const y = Math.min(c[0].y, c[1].y);
          const w = Math.abs(c[1].x - c[0].x);
          const h = Math.abs(c[1].y - c[0].y);
          return [{
            type: "rect",
            attrs: { x: x, y: y, width: w, height: h },
            styles: { style: "stroke_fill", color: "rgba(56,189,248,0.16)", borderColor: "#38BDF8", borderSize: 1.5 }
          }];
        }
      });
      registry.klinecharts.zoneRegistered = true;
    }

    const chart = K.init(el, { timezone: s.tz, styles: "dark" });
    if (!chart) throw new Error("KLineCharts could not create a chart");
    chart.setSymbol({ ticker: "PAPERPULSE", pricePrecision: 2, volumePrecision: 0 });
    chart.setPeriod({ type: "minute", span: 1 });
    chart.setDataLoader({
      getBars: function (params) {
        if (params.type === "init") {
          params.callback(s.candles.map(function (c) {
            return { timestamp: c.time * 1000, open: c.open, high: c.high, low: c.low, close: c.close, volume: c.volume || 0 };
          }), false);
        } else {
          params.callback([], false);
        }
      }
    });

    // --- Built-in Indicator catalog & state ---
    const MAIN_INDICATORS = [
      { id: "MA", label: "MA" },
      { id: "EMA", label: "EMA" },
      { id: "BOLL", label: "BOLL" },
      { id: "SAR", label: "SAR" },
      { id: "BBI", label: "BBI" },
      { id: "SMA", label: "SMA" }
    ];
    const SUB_INDICATORS = [
      { id: "VOL", label: "VOL" },
      { id: "RSI", label: "RSI" },
      { id: "MACD", label: "MACD" },
      { id: "KDJ", label: "KDJ" },
      { id: "DMI", label: "DMI / ADX" },
      { id: "CCI", label: "CCI" },
      { id: "OBV", label: "OBV" },
      { id: "WR", label: "WR" },
      { id: "AO", label: "AO" },
      { id: "MTM", label: "MTM" },
      { id: "ROC", label: "ROC" },
      { id: "TRIX", label: "TRIX" },
      { id: "BIAS", label: "BIAS" }
    ];
    const MAIN_INDICATOR_SET = new Set(MAIN_INDICATORS.map(function (i) { return i.id; }));
    const ALL_INDICATOR_SET = new Set(MAIN_INDICATORS.concat(SUB_INDICATORS).map(function (i) { return i.id; }));
    const INDICATOR_STORAGE_KEY = "paperpulse.kline.indicators.v1";
    const INDICATOR_PRESETS = [
      { label: "Day Trade", list: ["EMA", "BOLL", "VOL", "RSI", "MACD"] },
      { label: "Trend", list: ["MA", "SAR", "VOL", "DMI"] },
      { label: "Momentum", list: ["EMA", "VOL", "RSI", "KDJ"] },
      { label: "Clean", list: [] }
    ];

    // Map<indicatorName, { id: string, paneId: string | null }>
    const activeIndicators = new Map();
    let userManagedVol = false;

    function loadSavedIndicators() {
      try {
        const raw = localStorage.getItem(INDICATOR_STORAGE_KEY);
        if (raw) {
          const parsed = JSON.parse(raw);
          if (Array.isArray(parsed)) return parsed.filter(function (n) { return ALL_INDICATOR_SET.has(n); });
        }
      } catch (_) {}
      // Out-of-the-box TradingView Advanced feel: EMA overlay + Volume + RSI sub-pane.
      return ["EMA", "VOL", "RSI"];
    }

    function saveIndicators() {
      try {
        localStorage.setItem(INDICATOR_STORAGE_KEY, JSON.stringify(Array.from(activeIndicators.keys())));
      } catch (_) {}
    }

    function subPaneHeight() {
      const h = el.clientHeight || window.innerHeight || 360;
      return Math.max(64, Math.min(96, Math.floor(h * 0.22)));
    }

    function enableIndicator(name) {
      if (!ALL_INDICATOR_SET.has(name) || activeIndicators.has(name)) return;
      try {
        if (MAIN_INDICATOR_SET.has(name)) {
          const id = chart.createIndicator({ name: name, paneId: "candle_pane" }, true);
          if (id) activeIndicators.set(name, { id: id, paneId: "candle_pane" });
        } else {
          const paneId = "kl_pane_" + name.toLowerCase();
          const id = chart.createIndicator({ name: name, paneId: paneId }, false);
          if (id) {
            activeIndicators.set(name, { id: id, paneId: paneId });
            try { chart.setPaneOptions({ id: paneId, height: subPaneHeight(), minHeight: 54 }); } catch (_) {}
          }
        }
      } catch (e) {
        console.warn("KLineCharts indicator failed:", name, e && e.message ? e.message : e);
      }
    }

    function disableIndicator(name) {
      const entry = activeIndicators.get(name);
      if (!entry) return;
      try { chart.removeIndicator({ id: entry.id }); } catch (_) {
        try { chart.removeIndicator({ name: name, paneId: entry.paneId }); } catch (__) {}
      }
      activeIndicators.delete(name);
    }

    function toggleIndicator(name, persist) {
      if (name === "VOL") userManagedVol = true;
      if (activeIndicators.has(name)) disableIndicator(name);
      else enableIndicator(name);
      if (persist !== false) saveIndicators();
      syncControlsUi();
    }

    function applyIndicatorPreset(list) {
      userManagedVol = true;
      Array.from(activeIndicators.keys()).forEach(function (k) { disableIndicator(k); });
      list.forEach(function (name) { enableIndicator(name); });
      saveIndicators();
      syncControlsUi();
    }

    // --- Interactive Draggable Drawing Toolbar & per-symbol persistence ---
    const KL_DRAW_TOOLS = [
      ["segment", "Trend", "Trendline"],
      ["rayLine", "Ray", "Ray"],
      ["straightLine", "Ext", "Extended Line"],
      ["horizontalStraightLine", "H-Line", "Horizontal Line"],
      ["verticalStraightLine", "V-Line", "Vertical Line"],
      ["ppRect", "Rect", "Rectangle Zone"],
      ["fibonacciLine", "Fib", "Fibonacci Retracement"],
      ["parallelStraightLine", "Chan", "Parallel Channel"],
      ["priceChannelLine", "P-Ch", "Price Channel"],
      ["brush", "Brush", "Freehand Brush"],
      ["simpleAnnotation", "Note", "Text Pin"]
    ];

    let symbolKey = "";
    let activeDrawTool = null;
    let activeDrawOverlayId = null;
    let selectedUserOverlayId = null;
    let drawingsLocked = false;
    let drawMagnet = false;
    let drawBarOpen = (el.clientHeight || window.innerHeight || 360) >= 260;
    let indPanelOpen = false;
    let restoringDrawings = false;
    let userDrawCount = 0;

    function drawStorageKey() {
      return "paperpulse.kline.drawings." + (symbolKey || "_");
    }

    function persistUserDrawings() {
      if (restoringDrawings) return;
      try {
        const list = chart.getOverlays({ groupId: "user_draw" }) || [];
        const serialized = list
          .filter(function (o) { return o && Array.isArray(o.points) && o.points.length > 0; })
          .map(function (o) {
            return {
              name: o.name,
              points: o.points.map(function (pt) {
                return { timestamp: pt.timestamp, value: pt.value };
              }),
              extendData: o.extendData != null ? o.extendData : undefined,
              lock: !!o.lock,
              mode: o.mode || "normal"
            };
          });
        userDrawCount = serialized.length;
        localStorage.setItem(drawStorageKey(), JSON.stringify(serialized));
        host.emit("onUserDrawingsChanged", symbolKey, userDrawCount);
      } catch (_) {}
    }

    function makeUserOverlayHandlers(toolName) {
      return {
        groupId: "user_draw",
        lock: drawingsLocked,
        mode: drawMagnet ? "weak_magnet" : "normal",
        extendData: toolName === "simpleAnnotation" ? "Note" : undefined,
        onDrawEnd: function (ev) {
          activeDrawTool = null;
          activeDrawOverlayId = null;
          if (ev && ev.overlay && ev.overlay.id) selectedUserOverlayId = ev.overlay.id;
          persistUserDrawings();
          syncControlsUi();
        },
        onPressedMoveEnd: function () {
          persistUserDrawings();
        },
        onSelected: function (ev) {
          if (ev && ev.overlay && ev.overlay.id) selectedUserOverlayId = ev.overlay.id;
        },
        onDeselected: function (ev) {
          if (ev && ev.overlay && ev.overlay.id === selectedUserOverlayId) selectedUserOverlayId = null;
        }
      };
    }

    function cancelActiveDrawTool() {
      if (activeDrawOverlayId) {
        try {
          const matches = chart.getOverlays({ id: activeDrawOverlayId }) || [];
          if (matches[0] && typeof matches[0].isDrawing === "function" && matches[0].isDrawing()) {
            chart.removeOverlay({ id: activeDrawOverlayId });
          }
        } catch (_) {}
      }
      activeDrawTool = null;
      activeDrawOverlayId = null;
      syncControlsUi();
    }

    function startDrawTool(toolName) {
      if (activeDrawTool === toolName) {
        cancelActiveDrawTool();
        return;
      }
      cancelActiveDrawTool();
      activeDrawTool = toolName;
      indPanelOpen = false;
      try {
        const def = Object.assign({ name: toolName }, makeUserOverlayHandlers(toolName));
        const id = chart.createOverlay(def);
        activeDrawOverlayId = Array.isArray(id) ? id[0] : id;
      } catch (e) {
        activeDrawTool = null;
        activeDrawOverlayId = null;
        console.warn("KLineCharts draw tool failed:", toolName, e && e.message ? e.message : e);
      }
      syncControlsUi();
    }

    function deleteSelectedOrLastDrawing() {
      if (selectedUserOverlayId) {
        try { chart.removeOverlay({ id: selectedUserOverlayId }); } catch (_) {}
        selectedUserOverlayId = null;
      } else {
        try {
          const all = chart.getOverlays({ groupId: "user_draw" }) || [];
          if (all.length) chart.removeOverlay({ id: all[all.length - 1].id });
        } catch (_) {}
      }
      persistUserDrawings();
      syncControlsUi();
    }

    function toggleDrawingsLock() {
      drawingsLocked = !drawingsLocked;
      try { chart.overrideOverlay({ groupId: "user_draw", lock: drawingsLocked }); } catch (_) {}
      persistUserDrawings();
      syncControlsUi();
    }

    function clearUserDrawings() {
      cancelActiveDrawTool();
      selectedUserOverlayId = null;
      try { chart.removeOverlay({ groupId: "user_draw" }); } catch (_) {}
      persistUserDrawings();
      syncControlsUi();
    }

    function restoreUserDrawings() {
      restoringDrawings = true;
      try {
        chart.removeOverlay({ groupId: "user_draw" });
        const raw = localStorage.getItem(drawStorageKey());
        if (!raw) {
          userDrawCount = 0;
          return;
        }
        const saved = JSON.parse(raw);
        if (!Array.isArray(saved)) return;
        saved.forEach(function (item) {
          if (!item || !item.name || !Array.isArray(item.points) || !item.points.length) return;
          const def = Object.assign(
            {
              name: item.name,
              points: item.points,
              lock: !!item.lock || drawingsLocked,
              mode: item.mode || "normal"
            },
            makeUserOverlayHandlers(item.name)
          );
          if (item.extendData !== undefined) def.extendData = item.extendData;
          try { chart.createOverlay(def); } catch (_) {}
        });
        userDrawCount = saved.length;
      } catch (_) {
      } finally {
        restoringDrawings = false;
      }
    }

    // --- On-chart TradingView-style UI (Top-right controls + Indicator Picker + Left Drawing Bar) ---
    const root = el.parentElement || document.body;
    ["kl-topbar", "kl-ind-panel", "kl-draw-toolbar"].forEach(function (id) {
      const old = document.getElementById(id);
      if (old) old.remove();
    });

    const topBar = document.createElement("div");
    topBar.id = "kl-topbar";

    const indBtn = document.createElement("button");
    indBtn.type = "button";
    indBtn.setAttribute("data-action", "indicators");
    indBtn.title = "Indicators & Sub-panes";
    indBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      indPanelOpen = !indPanelOpen;
      syncControlsUi();
    });

    const drawToggleBtn = document.createElement("button");
    drawToggleBtn.type = "button";
    drawToggleBtn.setAttribute("data-action", "draw-toggle");
    drawToggleBtn.title = "Toggle Drawing Toolbar";
    drawToggleBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      drawBarOpen = !drawBarOpen;
      if (!drawBarOpen) cancelActiveDrawTool();
      applyAppearance();
      syncControlsUi();
    });

    topBar.appendChild(indBtn);
    topBar.appendChild(drawToggleBtn);
    root.appendChild(topBar);

    const indPanel = document.createElement("div");
    indPanel.id = "kl-ind-panel";
    indPanel.setAttribute("role", "dialog");
    indPanel.setAttribute("aria-label", "KLineCharts Indicators");
    indPanel.addEventListener("click", function (e) { e.stopPropagation(); });

    const indHdr = document.createElement("div");
    indHdr.className = "kl-ind-hdr";
    const indTitle = document.createElement("span");
    indTitle.textContent = "Indicators & Studies";
    const indClose = document.createElement("button");
    indClose.type = "button";
    indClose.className = "kl-ind-close";
    indClose.textContent = "×";
    indClose.title = "Close";
    indClose.addEventListener("click", function () { indPanelOpen = false; syncControlsUi(); });
    indHdr.appendChild(indTitle);
    indHdr.appendChild(indClose);
    indPanel.appendChild(indHdr);

    function addIndSection(titleText, items, isPreset) {
      const sec = document.createElement("div");
      sec.className = "kl-ind-sec";
      sec.textContent = titleText;
      const grid = document.createElement("div");
      grid.className = "kl-ind-grid";
      items.forEach(function (item) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = isPreset ? "kl-ind-chip preset" : "kl-ind-chip";
        b.textContent = item.label;
        if (!isPreset) b.setAttribute("data-ind", item.id);
        b.addEventListener("click", function (e) {
          e.stopPropagation();
          if (isPreset) applyIndicatorPreset(item.list);
          else toggleIndicator(item.id, true);
        });
        grid.appendChild(b);
      });
      indPanel.appendChild(sec);
      indPanel.appendChild(grid);
    }

    addIndSection("Quick Presets", INDICATOR_PRESETS, true);
    addIndSection("Main Chart Overlays", MAIN_INDICATORS, false);
    addIndSection("Separate Sub-Panes", SUB_INDICATORS, false);
    root.appendChild(indPanel);

    const drawBar = document.createElement("div");
    drawBar.id = "kl-draw-toolbar";
    drawBar.setAttribute("role", "toolbar");
    drawBar.setAttribute("aria-label", "KLineCharts Drawing Tools");
    function addDrawBtn(label, title, attrs, onClick) {
      const b = document.createElement("button");
      b.type = "button";
      b.textContent = label;
      b.title = title;
      Object.keys(attrs).forEach(function (k) { b.setAttribute(k, attrs[k]); });
      b.addEventListener("click", function (e) { e.stopPropagation(); onClick(); syncControlsUi(); });
      drawBar.appendChild(b);
      return b;
    }
    KL_DRAW_TOOLS.forEach(function (t) {
      addDrawBtn(t[1], t[2], { "data-tool": t[0] }, function () { startDrawTool(t[0]); });
    });
    const magBtn = addDrawBtn("Mag", "Magnet snap to OHLC", { "data-action": "magnet" }, function () {
      drawMagnet = !drawMagnet;
    });
    addDrawBtn("Del", "Delete selected or last drawing", { "data-action": "delete" }, deleteSelectedOrLastDrawing);
    const lockBtn = addDrawBtn("Lock", "Lock / unlock drawings", { "data-action": "lock" }, toggleDrawingsLock);
    addDrawBtn("Clear", "Remove all drawings", { "data-action": "clear" }, clearUserDrawings);
    drawBar.style.display = "flex";
    root.appendChild(drawBar);

    function syncControlsUi() {
      const count = activeIndicators.size;
      indBtn.textContent = count > 0 ? ("fx " + count) : "fx Indicators";
      indBtn.classList.toggle("active", indPanelOpen);
      indPanel.classList.toggle("open", indPanelOpen);

      drawToggleBtn.textContent = activeDrawTool ? "✎ Drawing" : "✎ Draw";
      drawToggleBtn.classList.toggle("active", drawBarOpen || !!activeDrawTool);
      drawBar.classList.toggle("collapsed", !drawBarOpen);

      Array.prototype.forEach.call(indPanel.querySelectorAll("button[data-ind]"), function (b) {
        b.classList.toggle("active", activeIndicators.has(b.getAttribute("data-ind")));
      });
      Array.prototype.forEach.call(drawBar.querySelectorAll("button[data-tool]"), function (b) {
        b.classList.toggle("active", b.getAttribute("data-tool") === activeDrawTool);
      });
      magBtn.classList.toggle("active", drawMagnet);
      lockBtn.classList.toggle("active", drawingsLocked);
    }

    // --- App-supplied overlays (strictly scoped to groupId: "pp_app" + PP_LINE_* indicators) ---
    let lineIndicators = [];
    let lineSeq = 0;

    function removeOurs() {
      try { chart.removeOverlay({ groupId: "pp_app" }); } catch (_) {}
      lineIndicators.forEach(function (id) { try { chart.removeIndicator({ id: id }); } catch (_) {} });
      lineIndicators = [];
    }

    function addAppOverlay(def) {
      chart.createOverlay(Object.assign({ groupId: "pp_app" }, def));
    }

    /** One custom indicator per line: KLineCharts draws indicator lines with gaps at missing values. */
    function addLineIndicator(points, color, width, dashed) {
      const name = "PP_LINE_" + (++lineSeq);
      const values = new Map();
      (points || []).forEach(function (p) {
        if (p && Number.isFinite(p.time) && Number.isFinite(p.value)) values.set(p.time * 1000, p.value);
      });
      K.registerIndicator({
        name: name,
        shortName: "",
        series: "price",
        precision: 2,
        figures: [{ key: "v", title: "", type: "line" }],
        calc: function (list) { return list.map(function (d) { return { v: values.has(d.timestamp) ? values.get(d.timestamp) : undefined }; }); }
      });
      const id = chart.createIndicator({
        name: name,
        paneId: "candle_pane",
        styles: { lines: [{ color: color, size: width || 1, style: dashed ? "dashed" : "solid", dashedValue: [4, 3], smooth: false }] }
      }, true);
      if (id) lineIndicators.push(id);
    }

    function applyOverlays() {
      removeOurs();
      if (s.visibility.sma20 && s.sma.length) addLineIndicator(s.sma, "#FACC15", 1.5, false);
      if (s.visibility.renko) {
        if (s.renkoBull.length) addLineIndicator(s.renkoBull, "#00E676", 2, false);
        if (s.renkoBear.length) addLineIndicator(s.renkoBear, "#FF5252", 2, false);
      }
      s.lines.forEach(function (l) {
        const pts = (l.points || []).filter(function (p) { return Number.isFinite(p.value); });
        if (pts.length === 2) {
          addAppOverlay({
            name: "segment", lock: true, points: pts.map(function (p) { return { timestamp: p.time * 1000, value: p.value }; }),
            styles: { line: { color: l.color, size: l.width || 1, style: l.style === 2 ? "dashed" : "solid" } }
          });
        } else if (pts.length > 2) {
          addLineIndicator(l.points, l.color, l.width, l.style === 2);
        }
      });
      const last = lastCandle(s);
      s.priceLines.forEach(function (p) {
        addAppOverlay({
          name: "horizontalStraightLine", lock: true,
          points: [{ timestamp: last ? last.time * 1000 : Date.now(), value: p.price }],
          styles: { line: { color: p.color, size: p.width, style: p.dashed ? "dashed" : "solid" } }
        });
      });
      s.zones.forEach(function (z) {
        const start = s.candles[Math.max(0, nearestIndex(s, z.start))];
        const end = z.end ? s.candles[Math.max(0, nearestIndex(s, z.end))] : last;
        if (!start || !end) return;
        addAppOverlay({
          name: "ppZone", lock: true,
          points: [{ timestamp: start.time * 1000, value: z.high }, { timestamp: end.time * 1000, value: z.low }],
          extendData: { color: z.color, label: z.label, toRightEdge: !z.end }
        });
      });
      s.markers.forEach(function (m) {
        const i = nearestIndex(s, m.time);
        const bar = s.candles[i];
        if (!bar) return;
        const value = Number.isFinite(m.price) ? m.price : (m.position === "belowBar" ? bar.low : bar.high);
        addAppOverlay({
          name: "simpleAnnotation", lock: true,
          points: [{ timestamp: bar.time * 1000, value: value }],
          extendData: m.text || "•",
          styles: { text: { color: "#FFFFFF", backgroundColor: m.color, borderColor: m.color }, line: { color: m.color } }
        });
      });
    }

    function applyAppearance() {
      document.documentElement.classList.toggle("light", s.theme === "light");
      try { chart.setStyles(s.theme); } catch (_) {}
      const candleType = s.style === "hollow" ? "candle_up_stroke" : (s.style === "area" || s.style === "line") ? "area" : "candle_solid";
      const t = THEMES[s.theme];
      const legendLeft = drawBarOpen ? 46 : 6;
      chart.setStyles({
        grid: {
          horizontal: { color: t.grid },
          vertical: { show: false }
        },
        candle: {
          type: candleType,
          bar: { upColor: t.up, downColor: t.down, upBorderColor: t.up, downBorderColor: t.down, upWickColor: t.up, downWickColor: t.down },
          area: { lineColor: t.area, backgroundColor: s.style === "line" ? [{ offset: 0, color: "rgba(0,0,0,0)" }, { offset: 1, color: "rgba(0,0,0,0)" }] : [{ offset: 0, color: rgba(t.area, 0.02) }, { offset: 1, color: rgba(t.area, 0.22) }] },
          tooltip: {
            showRule: "always",
            showType: "standard",
            offsetLeft: legendLeft,
            offsetTop: 6,
            text: { size: 11, color: t.text }
          }
        },
        indicator: {
          tooltip: {
            showRule: "always",
            showType: "standard",
            offsetLeft: legendLeft,
            offsetTop: 4,
            text: { size: 11, color: t.text }
          }
        },
        separator: { color: t.border },
        xAxis: { axisLine: { color: t.border }, tickText: { color: t.text, size: 10 } },
        yAxis: { type: s.log ? "log" : "normal", axisLine: { color: t.border }, tickText: { color: t.text, size: 10 } },
        crosshair: { horizontal: { line: { color: t.crosshair } }, vertical: { line: { color: t.crosshair } } }
      });
      try { chart.setTimezone(s.tz); } catch (_) {}
      el.style.background = t.background;
    }

    let initializedIndicators = false;
    let drawingsRestoredForData = false;

    const render = frameScheduler(function (reason) {
      if (reason === "appearance") applyAppearance();
      if (reason === "data" || reason === "appearance") {
        chart.resetData();
        if (!initializedIndicators) {
          initializedIndicators = true;
          loadSavedIndicators().forEach(function (name) {
            if (name === "VOL" && !s.visibility.volume) return;
            enableIndicator(name);
          });
          syncControlsUi();
        } else if (!userManagedVol) {
          if (s.visibility.volume && !activeIndicators.has("VOL")) enableIndicator("VOL");
          if (!s.visibility.volume && activeIndicators.has("VOL")) disableIndicator("VOL");
          syncControlsUi();
        }
        if (s.candles.length && !drawingsRestoredForData) {
          drawingsRestoredForData = true;
          restoreUserDrawings();
        }
      }
      if (reason !== "fit") applyOverlays();
      if (reason === "fit") {
        const w = el.clientWidth || 360;
        if (s.candles.length) chart.setBarSpace(Math.max(1, Math.min(20, (w - 70) / s.candles.length)));
        chart.scrollToRealTime();
      }
    });

    chart.subscribeAction("onCrosshairChange", function (data) {
      const k = data && (data.kLineData || (data.crosshair && data.crosshair.kLineData));
      if (k && Number.isFinite(k.timestamp)) {
        host.emit("onCrosshairMove", k.timestamp / 1000, k.open, k.high, k.low, k.close, k.volume || 0, true);
      } else {
        emitBar(host, lastCandle(s), false);
      }
    });
    el.addEventListener("click", function (e) {
      if (indPanelOpen) {
        indPanelOpen = false;
        syncControlsUi();
        return;
      }
      // Do not trigger tap-to-trade while the user is placing an interactive drawing anchor.
      if (activeDrawTool) return;
      const rect = el.getBoundingClientRect();
      const x = e.clientX - rect.left, y = e.clientY - rect.top;
      let p = null;
      try { p = chart.convertFromPixel([{ x: x, y: y }], { paneId: "candle_pane" }); } catch (_) {}
      if (Array.isArray(p)) p = p[0];
      if (p && Number.isFinite(p.value)) {
        host.emit("onChartClick", x, y, p.value, Number.isFinite(p.timestamp) ? p.timestamp / 1000 : 0);
      }
    });
    if (typeof ResizeObserver !== "undefined") {
      new ResizeObserver(function () {
        if (el.clientWidth > 1 && el.clientHeight > 1) chart.resize();
      }).observe(el);
    }

    applyAppearance();
    syncControlsUi();
    host.emit("onDrawingToolsReady");

    const cmds = baseCommands(s, render);
    const setCandles = cmds.setCandles;
    cmds.setCandles = function (json) { setCandles(json); emitBar(host, lastCandle(s), false); };
    // Sync ticker legend + per-symbol saved drawings.
    cmds.setSymbol = function (symbol) {
      if (typeof symbol === "string" && symbol) {
        chart.setSymbol({ ticker: symbol, pricePrecision: 2, volumePrecision: 0 });
        if (symbol !== symbolKey) {
          symbolKey = symbol;
          if (s.candles.length) {
            drawingsRestoredForData = true;
            restoreUserDrawings();
          }
        }
      }
    };
    cmds.startDrawingTool = function (tool) { if (tool) startDrawTool(String(tool)); };
    cmds.stopDrawingTool = cancelActiveDrawTool;
    cmds.clearUserDrawings = clearUserDrawings;
    cmds.toggleIndicator = function (name) { if (name) toggleIndicator(String(name).toUpperCase(), true); };
    return cmds;
  };

  // ---------------------------------------------------------------------------------------------
  // openalgo-charts
  // ---------------------------------------------------------------------------------------------
  registry.openalgo = function (el, host) {
    const O = window.OpenAlgoCharts;
    if (!O || typeof O.createChart !== "function") throw new Error("openalgo-charts did not load");
    const s = newState();
    const chart = O.createChart(el);
    let price = chart.addSeries("candlestick");
    let volume = null;
    let sma = null;
    let extra = [];
    let priceLines = [];
    let markers = null;
    try { markers = price.createMarkers(); } catch (_) {}

    function lineData(points) {
      return (points || [])
        .filter(function (p) { return p && Number.isFinite(p.time); })
        .map(function (p) { return Number.isFinite(p.value) ? { time: p.time, value: p.value } : { time: p.time }; });
    }

    function applyAppearance() {
      const t = THEMES[s.theme];
      try { chart.setTheme(s.theme === "light" ? O.lightTheme : O.darkTheme); } catch (_) {}
      try { chart.setTimezone(s.tz); } catch (_) {}
      try { chart.setPriceScaleOptions({ mode: s.log ? "logarithmic" : "linear" }); } catch (_) {}
      const type = s.style === "hollow" ? "hollow-candle" : s.style === "area" ? "area" : s.style === "line" ? "line" : "candlestick";
      try { chart.setSeriesType(price, type); } catch (_) {}
      try { chart.setWatermarkOptions(s.watermark ? { visible: true, text: s.watermark } : false); } catch (_) {}
      el.style.background = t.background;
    }

    function applyData() {
      price.setData(s.candles.map(function (c) {
        return { time: c.time, open: c.open, high: c.high, low: c.low, close: c.close, volume: c.volume || 0 };
      }));
      if (s.visibility.volume && s.volume.length) {
        if (!volume) { try { volume = chart.addSeries("histogram", { paneIndex: 1 }); } catch (_) { volume = null; } }
        if (volume) {
          volume.setData(s.volume.filter(function (v) { return Number.isFinite(v.time) && Number.isFinite(v.value); })
            .map(function (v) { return { time: v.time, value: v.value, color: v.color }; }));
        }
      } else if (volume) {
        try { volume.remove(); } catch (_) {}
        volume = null;
      }
    }

    function applyOverlays() {
      if (s.visibility.sma20 && s.sma.length) {
        if (!sma) sma = chart.addSeries("line", { style: { color: "#FACC15", lineWidth: 1.5 } });
        sma.setData(lineData(s.sma));
      } else if (sma) { try { sma.remove(); } catch (_) {} sma = null; }

      extra.forEach(function (x) { try { x.remove(); } catch (_) {} });
      extra = [];
      const lines = s.lines.slice();
      if (s.visibility.renko) {
        if (s.renkoBull.length) lines.push({ points: s.renkoBull, color: "#00E676", width: 2 });
        if (s.renkoBear.length) lines.push({ points: s.renkoBear, color: "#FF5252", width: 2 });
      }
      lines.forEach(function (l) {
        const series = chart.addSeries("line", { style: { color: l.color || "#38BDF8", lineWidth: l.width || 2, lineStyle: l.style === 2 ? "dashed" : "solid" } });
        series.setData(lineData(l.points));
        extra.push(series);
      });

      priceLines.forEach(function (pl) { try { chart.removePrimitive(pl); } catch (_) {} });
      priceLines = [];
      s.priceLines.forEach(function (p) {
        try {
          priceLines.push(chart.addPriceLine({ price: p.price, color: p.color, lineWidth: p.width, dashed: p.dashed, label: p.title }));
        } catch (_) {}
      });

      if (markers) {
        markers.setMarkers(s.markers.slice().sort(function (a, b) { return a.time - b.time; }).map(function (m) {
          const atPrice = m.position === "atPriceMiddle" || m.position === "atPriceTop" || m.position === "atPriceBottom";
          return {
            time: m.time,
            position: atPrice && Number.isFinite(m.price) ? "atPrice" : (m.position === "belowBar" ? "belowBar" : "aboveBar"),
            price: Number.isFinite(m.price) ? m.price : undefined,
            shape: ["arrowUp", "arrowDown", "circle", "square"].indexOf(m.shape) >= 0 ? m.shape : "circle",
            size: "small",
            color: m.color || "#2962FF",
            text: m.text || undefined
          };
        }));
      }
    }

    const render = frameScheduler(function (reason) {
      if (reason === "appearance") applyAppearance();
      if (reason === "appearance" || reason === "data") applyData();
      if (reason !== "fit") applyOverlays();
      if (reason === "fit") chart.fitContent();
    });

    chart.subscribeCrosshairMove(function (e) {
      if (e && e.bar && Number.isFinite(e.bar.time)) {
        host.emit("onCrosshairMove", e.bar.time, e.bar.open, e.bar.high, e.bar.low, e.bar.close, e.bar.volume || 0, true);
      } else {
        emitBar(host, lastCandle(s), false);
      }
    });
    chart.on("click", function (e) {
      if (e && e.point && Number.isFinite(e.price)) host.emit("onChartClick", e.point.x, e.point.y, e.price, e.time || 0);
    });

    if (typeof ResizeObserver !== "undefined") {
      new ResizeObserver(function () {
        if (el.clientWidth > 1 && el.clientHeight > 1) {
          try { if (typeof chart.resize === "function") chart.resize(); } catch (_) {}
        }
      }).observe(el);
    }

    applyAppearance();
    const cmds = baseCommands(s, render);
    const setCandles = cmds.setCandles;
    cmds.setCandles = function (json) { setCandles(json); emitBar(host, lastCandle(s), false); };
    return cmds;
  };

  window.PaperPulseEngines = {
    capabilities: ENGINE_CAPABILITIES,
    has: function (id) { return typeof registry[id] === "function"; },
    create: function (id, el, host) {
      if (!this.has(id)) throw new Error("Unknown chart engine: " + id);
      return registry[id](el, host);
    }
  };
})();
