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
          const rs = (args.overlay && args.overlay.styles && args.overlay.styles.rect) || {};
          return [{
            type: "rect",
            attrs: { x: x, y: y, width: w, height: h },
            styles: {
              style: "stroke_fill",
              color: rs.color || "rgba(56,189,248,0.18)",
              borderColor: rs.borderColor || "#38BDF8",
              borderSize: Number.isFinite(rs.borderSize) ? rs.borderSize : 1.5,
              borderStyle: rs.borderStyle || "solid",
              borderDashedValue: rs.borderDashedValue || [5, 4]
            }
          }];
        }
      });
      // Non-interactive labelled horizontal line for Volume Profile POC / HVN / VAH / VAL on candle_pane.
      K.registerOverlay({
        name: "ppVpLine",
        totalStep: 2,
        needDefaultPointFigure: false,
        needDefaultXAxisFigure: false,
        needDefaultYAxisFigure: false,
        createPointFigures: function (args) {
          const c = args.coordinates;
          if (!c || !c.length) return [];
          const y = c[0].y;
          const b = args.bounding;
          const ext = (args.overlay && args.overlay.extendData) || {};
          const color = ext.color || "#F59E0B";
          const size = Number.isFinite(ext.size) ? ext.size : 1.5;
          const dashed = !!ext.dashed;
          const figs = [
            {
              type: "line",
              ignoreEvent: true,
              attrs: { coordinates: [{ x: 0, y: y }, { x: b.width, y: y }] },
              styles: {
                style: dashed ? "dashed" : "solid",
                color: color,
                size: size,
                dashedValue: [5, 4]
              }
            }
          ];
          if (ext.label) {
            figs.push({
              type: "text",
              ignoreEvent: true,
              attrs: {
                x: Math.max(6, b.width - 6),
                y: y - 3,
                text: ext.label,
                align: "right",
                baseline: "bottom"
              },
              styles: {
                color: ext.textColor || "#0B1220",
                backgroundColor: color,
                borderRadius: 3,
                paddingLeft: 4,
                paddingRight: 4,
                paddingTop: 1,
                paddingBottom: 1,
                size: 10
              }
            });
          }
          return figs;
        }
      });
      registry.klinecharts.zoneRegistered = true;
    }

    // --- Volume Profile computation (shared by VP sub-pane + candle_pane POC/HVN lines) ---
    function computeVolumeProfile(bars, numBins) {
      const binsCount = numBins || 24;
      if (!bars || bars.length < 2) return null;
      let minP = Infinity;
      let maxP = -Infinity;
      let totalRawVol = 0;
      for (let i = 0; i < bars.length; i++) {
        const b = bars[i];
        if (!b || !Number.isFinite(b.low) || !Number.isFinite(b.high)) continue;
        if (b.low < minP) minP = b.low;
        if (b.high > maxP) maxP = b.high;
        totalRawVol += Number.isFinite(b.volume) && b.volume > 0 ? b.volume : 0;
      }
      if (!Number.isFinite(minP) || !Number.isFinite(maxP) || maxP <= minP) return null;
      const step = (maxP - minP) / binsCount;
      const upVol = new Float64Array(binsCount);
      const downVol = new Float64Array(binsCount);
      const totalVol = new Float64Array(binsCount);
      const useUnitVol = !(totalRawVol > 0);

      for (let i = 0; i < bars.length; i++) {
        const b = bars[i];
        if (!b || !Number.isFinite(b.low) || !Number.isFinite(b.high)) continue;
        const vol = useUnitVol ? 1 : (Number.isFinite(b.volume) && b.volume > 0 ? b.volume : 0);
        if (!(vol > 0)) continue;
        const isUp = b.close >= b.open;
        const loIdx = Math.max(0, Math.min(binsCount - 1, Math.floor((b.low - minP) / step)));
        const hiIdx = Math.max(0, Math.min(binsCount - 1, Math.floor((b.high - minP) / step)));
        const span = Math.max(1, hiIdx - loIdx + 1);
        const share = vol / span;
        for (let k = loIdx; k <= hiIdx; k++) {
          if (isUp) upVol[k] += share; else downVol[k] += share;
          totalVol[k] += share;
        }
      }

      let pocIdx = 0;
      let maxVol = 0;
      let grandTotal = 0;
      for (let k = 0; k < binsCount; k++) {
        grandTotal += totalVol[k];
        if (totalVol[k] > maxVol) {
          maxVol = totalVol[k];
          pocIdx = k;
        }
      }
      if (!(maxVol > 0) || !(grandTotal > 0)) return null;

      // 70% Value Area expanding outward from POC.
      let vaLowIdx = pocIdx;
      let vaHighIdx = pocIdx;
      let vaAcc = totalVol[pocIdx];
      const vaTarget = grandTotal * 0.70;
      while (vaAcc < vaTarget && (vaLowIdx > 0 || vaHighIdx < binsCount - 1)) {
        const below = vaLowIdx > 0 ? totalVol[vaLowIdx - 1] : -1;
        const above = vaHighIdx < binsCount - 1 ? totalVol[vaHighIdx + 1] : -1;
        if (above >= below && vaHighIdx < binsCount - 1) {
          vaHighIdx++;
          vaAcc += totalVol[vaHighIdx];
        } else if (vaLowIdx > 0) {
          vaLowIdx--;
          vaAcc += totalVol[vaLowIdx];
        } else {
          break;
        }
      }

      // High-Volume Nodes (HVNs): local peaks (excluding POC) >= 65% of POC volume, spaced >= 2 bins apart.
      const hvnCandidates = [];
      for (let k = 0; k < binsCount; k++) {
        if (k === pocIdx) continue;
        const v = totalVol[k];
        if (v < maxVol * 0.65) continue;
        const prev = k > 0 ? totalVol[k - 1] : 0;
        const next = k < binsCount - 1 ? totalVol[k + 1] : 0;
        if (v >= prev && v >= next) {
          hvnCandidates.push({ index: k, price: minP + (k + 0.5) * step, volume: v });
        }
      }
      hvnCandidates.sort(function (a, b) { return b.volume - a.volume; });
      const hvns = [];
      for (let i = 0; i < hvnCandidates.length && hvns.length < 3; i++) {
        const c = hvnCandidates[i];
        if (Math.abs(c.index - pocIdx) < 2) continue;
        const tooClose = hvns.some(function (h) { return Math.abs(h.index - c.index) < 2; });
        if (!tooClose) hvns.push(c);
      }

      const hvnSet = new Set(hvns.map(function (h) { return h.index; }));
      const bins = [];
      for (let k = 0; k < binsCount; k++) {
        bins.push({
          index: k,
          low: minP + k * step,
          high: minP + (k + 1) * step,
          mid: minP + (k + 0.5) * step,
          up: upVol[k],
          down: downVol[k],
          total: totalVol[k],
          isPoc: k === pocIdx,
          isHvn: hvnSet.has(k),
          inVa: k >= vaLowIdx && k <= vaHighIdx
        });
      }
      return {
        minPrice: minP,
        maxPrice: maxP,
        pocIdx: pocIdx,
        pocPrice: minP + (pocIdx + 0.5) * step,
        vahPrice: minP + (vaHighIdx + 1) * step,
        valPrice: minP + vaLowIdx * step,
        vaLowIdx: vaLowIdx,
        vaHighIdx: vaHighIdx,
        maxVol: maxVol,
        totalVol: grandTotal,
        hvns: hvns,
        bins: bins
      };
    }

    function fmtVpPrice(p) {
      if (!Number.isFinite(p)) return "";
      return p >= 1000 ? p.toFixed(1) : p.toFixed(2);
    }

    if (!registry.klinecharts.vpRegistered && typeof K.registerIndicator === "function") {
      K.registerIndicator({
        name: "VP",
        shortName: "VP",
        precision: 2,
        series: "normal",
        figures: [
          { key: "poc", title: "POC: ", type: "line" },
          { key: "vah", title: "VAH: ", type: "line" },
          { key: "val", title: "VAL: ", type: "line" },
          { key: "hvn", title: "HVN: ", type: "line" }
        ],
        calc: function (dataList) {
          const prof = computeVolumeProfile(dataList, 24);
          if (!prof) return dataList.map(function () { return {}; });
          const topHvn = prof.hvns.length ? prof.hvns[0].price : undefined;
          return dataList.map(function () {
            return { poc: prof.pocPrice, vah: prof.vahPrice, val: prof.valPrice, hvn: topHvn };
          });
        },
        draw: function (params) {
          const ctx = params.ctx;
          const cChart = params.chart;
          const b = params.bounding;
          if (!ctx || !b || b.width < 20 || b.height < 20) return true;
          const allBars = typeof cChart.getDataList === "function" ? cChart.getDataList() : [];
          if (!allBars || allBars.length < 2) return true;
          let slice = allBars;
          if (typeof cChart.getVisibleRange === "function") {
            const vr = cChart.getVisibleRange();
            if (vr && Number.isFinite(vr.from) && Number.isFinite(vr.to) && vr.to - vr.from >= 4) {
              const from = Math.max(0, Math.floor(vr.from));
              const to = Math.min(allBars.length, Math.ceil(vr.to) + 1);
              if (to - from >= 4) slice = allBars.slice(from, to);
            }
          }
          const prof = computeVolumeProfile(slice, 24);
          if (!prof) return true;

          const isLight = document.documentElement.classList.contains("light");
          const padTop = 18; // leave breathing room for KLineCharts VP legend line
          const padBottom = 6;
          const padLeft = 6;
          const labelAreaW = 92;
          const usableH = Math.max(16, b.height - padTop - padBottom);
          const usableW = Math.max(24, b.width - padLeft - labelAreaW);
          const binH = usableH / prof.bins.length;
          const barGap = binH > 4 ? 1 : 0;

          // Value Area backdrop band
          const vaTopY = b.top + padTop + (prof.bins.length - 1 - prof.vaHighIdx) * binH;
          const vaBotY = b.top + padTop + (prof.bins.length - prof.vaLowIdx) * binH;
          ctx.fillStyle = isLight ? "rgba(37,99,235,0.07)" : "rgba(56,189,248,0.08)";
          ctx.fillRect(b.left + padLeft, vaTopY, usableW + labelAreaW - 4, Math.max(2, vaBotY - vaTopY));

          // Horizontal Volume Profile histogram bars (highest price at top, lowest at bottom)
          for (let k = 0; k < prof.bins.length; k++) {
            const bin = prof.bins[k];
            const ratio = bin.total / prof.maxVol;
            if (!(ratio > 0)) continue;
            const y = b.top + padTop + (prof.bins.length - 1 - k) * binH;
            const h = Math.max(1.5, binH - barGap);
            const totalW = Math.max(2, ratio * usableW);
            const upW = totalW * (bin.up / bin.total);
            const downW = Math.max(0, totalW - upW);

            if (bin.isPoc) {
              ctx.fillStyle = "rgba(245,158,11,0.92)";
              ctx.fillRect(b.left + padLeft, y, totalW, h);
            } else if (bin.isHvn) {
              ctx.fillStyle = isLight ? "rgba(2,132,199,0.72)" : "rgba(56,189,248,0.72)";
              ctx.fillRect(b.left + padLeft, y, upW, h);
              ctx.fillStyle = isLight ? "rgba(14,116,144,0.68)" : "rgba(14,165,233,0.52)";
              ctx.fillRect(b.left + padLeft + upW, y, downW, h);
              ctx.strokeStyle = "#38BDF8";
              ctx.lineWidth = 1;
              ctx.strokeRect(b.left + padLeft + 0.5, y + 0.5, Math.max(1, totalW - 1), Math.max(1, h - 1));
            } else {
              const alpha = bin.inVa ? 0.62 : 0.30;
              ctx.fillStyle = "rgba(16,185,129," + alpha + ")";
              ctx.fillRect(b.left + padLeft, y, upW, h);
              ctx.fillStyle = "rgba(244,63,94," + alpha + ")";
              ctx.fillRect(b.left + padLeft + upW, y, downW, h);
            }
          }

          // Helper to draw labelled horizontal level inside the VP sub-pane
          function drawLevel(binIdx, color, tag, dashed) {
            const y = b.top + padTop + (prof.bins.length - 1 - binIdx + 0.5) * binH;
            ctx.save();
            ctx.strokeStyle = color;
            ctx.lineWidth = dashed ? 1 : 1.5;
            if (dashed) ctx.setLineDash([4, 3]);
            ctx.beginPath();
            ctx.moveTo(b.left + padLeft, y);
            ctx.lineTo(b.left + b.width - 4, y);
            ctx.stroke();
            ctx.setLineDash([]);
            ctx.font = "600 9.5px -apple-system, BlinkMacSystemFont, sans-serif";
            const tw = ctx.measureText(tag).width + 8;
            const pillX = b.left + b.width - tw - 4;
            const pillY = Math.max(b.top + padTop, Math.min(b.top + b.height - 14, y - 7));
            ctx.fillStyle = color;
            ctx.fillRect(pillX, pillY, tw, 13);
            ctx.fillStyle = "#0B1220";
            ctx.textBaseline = "middle";
            ctx.fillText(tag, pillX + 4, pillY + 6.5);
            ctx.restore();
          }

          // Draw VAH / VAL subtle dashed lines
          drawLevel(prof.vaHighIdx, isLight ? "#64748B" : "#94A3B8", "VAH " + fmtVpPrice(prof.vahPrice), true);
          if (prof.vaLowIdx !== prof.vaHighIdx) {
            drawLevel(prof.vaLowIdx, isLight ? "#64748B" : "#94A3B8", "VAL " + fmtVpPrice(prof.valPrice), true);
          }
          // Draw top 2 HVNs
          prof.hvns.slice(0, 2).forEach(function (h) {
            drawLevel(h.index, "#38BDF8", "HVN " + fmtVpPrice(h.price), true);
          });
          // Draw POC last so it always sits cleanly on top
          drawLevel(prof.pocIdx, "#F59E0B", "POC " + fmtVpPrice(prof.pocPrice), false);
          return true;
        }
      });
      registry.klinecharts.vpRegistered = true;
    }

    // --- Custom MACD sub-pane (4-color momentum histogram + MACD line + Signal line + zero line) ---
    if (!registry.klinecharts.macdRegistered && typeof K.registerIndicator === "function") {
      K.registerIndicator({
        name: "MACD",
        shortName: "MACD",
        precision: 2,
        series: "normal",
        calcParams: [12, 26, 9],
        figures: [
          {
            key: "macd",
            title: "Hist: ",
            type: "bar",
            baseValue: 0,
            styles: function (data) {
              const cur = data && data.data && data.data.current && Number.isFinite(data.data.current.macd)
                ? data.data.current.macd : 0;
              const prev = data && data.data && data.data.prev && Number.isFinite(data.data.prev.macd)
                ? data.data.prev.macd : cur;
              let color;
              if (cur >= 0) {
                color = cur >= prev ? "#26A69A" : "rgba(38,166,154,0.45)";
              } else {
                color = cur <= prev ? "#EF5350" : "rgba(239,83,80,0.45)";
              }
              return { style: "fill", color: color, borderColor: color };
            }
          },
          {
            key: "dif",
            title: "MACD: ",
            type: "line",
            styles: function () { return { color: "#38BDF8", size: 1.6, style: "solid" }; }
          },
          {
            key: "dea",
            title: "Signal: ",
            type: "line",
            styles: function () { return { color: "#F59E0B", size: 1.4, style: "solid" }; }
          }
        ],
        calc: function (dataList, indicator) {
          const p = (indicator && Array.isArray(indicator.calcParams) && indicator.calcParams.length >= 3)
            ? indicator.calcParams : [12, 26, 9];
          const fast = Math.max(2, Number(p[0]) || 12);
          const slow = Math.max(fast + 1, Number(p[1]) || 26);
          const sig = Math.max(2, Number(p[2]) || 9);
          const kFast = 2 / (fast + 1);
          const kSlow = 2 / (slow + 1);
          const kSig = 2 / (sig + 1);
          let emaFast = 0;
          let emaSlow = 0;
          let dea = 0;
          const out = [];
          for (let i = 0; i < dataList.length; i++) {
            const close = dataList[i].close;
            if (i === 0) {
              emaFast = close;
              emaSlow = close;
              dea = 0;
              out.push({ dif: 0, dea: 0, macd: 0 });
            } else {
              emaFast = (close - emaFast) * kFast + emaFast;
              emaSlow = (close - emaSlow) * kSlow + emaSlow;
              const dif = emaFast - emaSlow;
              dea = (dif - dea) * kSig + dea;
              const hist = dif - dea;
              out.push({ dif: dif, dea: dea, macd: hist });
            }
          }
          return out;
        },
        draw: function (params) {
          const ctx = params.ctx;
          const b = params.bounding;
          const yAxis = params.yAxis;
          if (!ctx || !b || !yAxis || typeof yAxis.convertToPixel !== "function") return false;
          const y0 = yAxis.convertToPixel(0);
          if (Number.isFinite(y0) && y0 >= b.top && y0 <= b.top + b.height) {
            const isLight = document.documentElement.classList.contains("light");
            ctx.save();
            ctx.strokeStyle = isLight ? "rgba(71,85,105,0.45)" : "rgba(148,163,184,0.42)";
            ctx.lineWidth = 1;
            ctx.setLineDash([4, 3]);
            ctx.beginPath();
            ctx.moveTo(b.left, Math.round(y0) + 0.5);
            ctx.lineTo(b.left + b.width, Math.round(y0) + 0.5);
            ctx.stroke();
            ctx.setLineDash([]);
            ctx.font = "600 9px -apple-system, BlinkMacSystemFont, sans-serif";
            ctx.fillStyle = isLight ? "rgba(71,85,105,0.75)" : "rgba(148,163,184,0.78)";
            ctx.textAlign = "right";
            ctx.textBaseline = "bottom";
            ctx.fillText("0.00", b.left + b.width - 4, y0 - 2);
            ctx.restore();
          }
          return false;
        }
      });
      registry.klinecharts.macdRegistered = true;
    }

    // --- Custom RSI sub-pane (Wilder RSI + signal MA + shaded Overbought/Oversold bands & lines) ---
    if (!registry.klinecharts.rsiRegistered && typeof K.registerIndicator === "function") {
      K.registerIndicator({
        name: "RSI",
        shortName: "RSI",
        precision: 2,
        series: "normal",
        minValue: 0,
        maxValue: 100,
        calcParams: [14, 70, 30],
        figures: [
          {
            key: "rsi",
            title: "RSI: ",
            type: "line",
            styles: function () { return { color: "#A855F7", size: 1.7, style: "solid" }; }
          },
          {
            key: "rsiMa",
            title: "MA: ",
            type: "line",
            styles: function () { return { color: "#FACC15", size: 1.15, style: "solid" }; }
          }
        ],
        calc: function (dataList, indicator) {
          const p = (indicator && Array.isArray(indicator.calcParams) && indicator.calcParams.length >= 1)
            ? indicator.calcParams : [14, 70, 30];
          const period = Math.max(2, Number(p[0]) || 14);
          const maPeriod = Math.min(14, Math.max(3, period));
          const out = new Array(dataList.length);
          const rsiVals = new Array(dataList.length);
          let avgGain = 0;
          let avgLoss = 0;
          let maSum = 0;
          let maCount = 0;
          const maWindow = [];

          for (let i = 0; i < dataList.length; i++) {
            if (i === 0) {
              out[i] = {};
              continue;
            }
            const delta = dataList[i].close - dataList[i - 1].close;
            const gain = delta > 0 ? delta : 0;
            const loss = delta < 0 ? -delta : 0;
            let rsiVal;
            if (i < period) {
              avgGain += gain;
              avgLoss += loss;
              out[i] = {};
              continue;
            } else if (i === period) {
              avgGain = (avgGain + gain) / period;
              avgLoss = (avgLoss + loss) / period;
            } else {
              avgGain = (avgGain * (period - 1) + gain) / period;
              avgLoss = (avgLoss * (period - 1) + loss) / period;
            }
            if (avgLoss === 0) {
              rsiVal = avgGain === 0 ? 50 : 100;
            } else {
              const rs = avgGain / avgLoss;
              rsiVal = 100 - (100 / (1 + rs));
            }
            rsiVals[i] = rsiVal;
            maWindow.push(rsiVal);
            maSum += rsiVal;
            maCount++;
            if (maWindow.length > maPeriod) {
              maSum -= maWindow.shift();
              maCount--;
            }
            const rsiMa = maCount >= maPeriod ? (maSum / maCount) : undefined;
            out[i] = rsiMa !== undefined ? { rsi: rsiVal, rsiMa: rsiMa } : { rsi: rsiVal };
          }
          return out;
        },
        draw: function (params) {
          const ctx = params.ctx;
          const b = params.bounding;
          const yAxis = params.yAxis;
          const ind = params.indicator;
          if (!ctx || !b || !yAxis || typeof yAxis.convertToPixel !== "function") return false;
          const cp = (ind && Array.isArray(ind.calcParams)) ? ind.calcParams : [14, 70, 30];
          const ob = Math.max(55, Math.min(95, Number(cp[1]) || 70));
          const os = Math.max(5, Math.min(45, Number(cp[2]) || 30));

          const yTop = yAxis.convertToPixel(100);
          const yOb = yAxis.convertToPixel(ob);
          const yMid = yAxis.convertToPixel(50);
          const yOs = yAxis.convertToPixel(os);
          const yBot = yAxis.convertToPixel(0);
          if (!Number.isFinite(yOb) || !Number.isFinite(yOs)) return false;

          const isLight = document.documentElement.classList.contains("light");
          ctx.save();
          ctx.beginPath();
          ctx.rect(b.left, b.top, b.width, b.height);
          ctx.clip();

          // Overbought zone fill (OB..100)
          const obTop = Math.max(b.top, Number.isFinite(yTop) ? yTop : b.top);
          if (yOb > obTop) {
            ctx.fillStyle = isLight ? "rgba(239,68,68,0.09)" : "rgba(239,68,68,0.12)";
            ctx.fillRect(b.left, obTop, b.width, yOb - obTop);
          }

          // Oversold zone fill (0..OS)
          const osBot = Math.min(b.top + b.height, Number.isFinite(yBot) ? yBot : (b.top + b.height));
          if (osBot > yOs) {
            ctx.fillStyle = isLight ? "rgba(16,185,129,0.09)" : "rgba(34,197,94,0.12)";
            ctx.fillRect(b.left, yOs, b.width, osBot - yOs);
          }

          // Midline (50) subtle reference
          if (Number.isFinite(yMid)) {
            ctx.strokeStyle = isLight ? "rgba(100,116,139,0.32)" : "rgba(148,163,184,0.28)";
            ctx.lineWidth = 1;
            ctx.setLineDash([2, 4]);
            ctx.beginPath();
            ctx.moveTo(b.left, Math.round(yMid) + 0.5);
            ctx.lineTo(b.left + b.width, Math.round(yMid) + 0.5);
            ctx.stroke();
          }

          function drawRsiBandLine(y, color, label) {
            ctx.strokeStyle = color;
            ctx.lineWidth = 1;
            ctx.setLineDash([4, 3]);
            ctx.beginPath();
            ctx.moveTo(b.left, Math.round(y) + 0.5);
            ctx.lineTo(b.left + b.width, Math.round(y) + 0.5);
            ctx.stroke();
            ctx.setLineDash([]);
            ctx.font = "600 9px -apple-system, BlinkMacSystemFont, sans-serif";
            const tw = ctx.measureText(label).width + 8;
            const px = b.left + b.width - tw - 4;
            const py = Math.max(b.top + 1, Math.min(b.top + b.height - 13, y - 6.5));
            ctx.fillStyle = color;
            ctx.fillRect(px, py, tw, 12);
            ctx.fillStyle = "#FFFFFF";
            ctx.textAlign = "left";
            ctx.textBaseline = "middle";
            ctx.fillText(label, px + 4, py + 6);
          }

          drawRsiBandLine(yOb, "#EF4444", "OB " + ob);
          drawRsiBandLine(yOs, "#10B981", "OS " + os);
          ctx.restore();
          return false;
        }
      });
      registry.klinecharts.rsiRegistered = true;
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
      { id: "VP", label: "Vol Profile (POC)" },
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
    const INDICATOR_STORAGE_KEY = "paperpulse.kline.indicators.v2";
    const INDICATOR_PARAMS_KEY = "paperpulse.kline.indicatorParams.v1";
    const MACD_PARAM_PRESETS = [
      { label: "12,26,9", params: [12, 26, 9] },
      { label: "8,17,9", params: [8, 17, 9] },
      { label: "5,13,5", params: [5, 13, 5] }
    ];
    const RSI_PARAM_PRESETS = [
      { label: "14 · 70/30", params: [14, 70, 30] },
      { label: "14 · 80/20", params: [14, 80, 20] },
      { label: "9 · 70/30", params: [9, 70, 30] },
      { label: "14 · 65/35", params: [14, 65, 35] }
    ];
    const INDICATOR_PRESETS = [
      { label: "Day Trade", list: ["EMA", "BOLL", "VOL", "MACD", "RSI"] },
      { label: "Oscillators", list: ["EMA", "MACD", "RSI"] },
      { label: "Vol Profile", list: ["EMA", "VP", "RSI"] },
      { label: "Trend", list: ["MA", "SAR", "VOL", "DMI"] },
      { label: "Clean", list: [] }
    ];

    function loadIndicatorParams() {
      try {
        const raw = localStorage.getItem(INDICATOR_PARAMS_KEY);
        if (raw) {
          const parsed = JSON.parse(raw);
          if (parsed && typeof parsed === "object") {
            return {
              MACD: Array.isArray(parsed.MACD) && parsed.MACD.length >= 3 ? parsed.MACD : [12, 26, 9],
              RSI: Array.isArray(parsed.RSI) && parsed.RSI.length >= 3 ? parsed.RSI : [14, 70, 30]
            };
          }
        }
      } catch (_) {}
      return { MACD: [12, 26, 9], RSI: [14, 70, 30] };
    }

    const indicatorParams = loadIndicatorParams();
    function saveIndicatorParams() {
      try { localStorage.setItem(INDICATOR_PARAMS_KEY, JSON.stringify(indicatorParams)); } catch (_) {}
    }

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
      // Out-of-the-box TradingView Advanced layout: EMA overlay + MACD & RSI sub-panes below KLineCharts.
      return ["EMA", "VOL", "MACD", "RSI"];
    }

    function saveIndicators() {
      try {
        localStorage.setItem(INDICATOR_STORAGE_KEY, JSON.stringify(Array.from(activeIndicators.keys())));
      } catch (_) {}
    }

    function subPaneHeight(name) {
      const h = el.clientHeight || window.innerHeight || 360;
      if (name === "VP") return Math.max(84, Math.min(124, Math.floor(h * 0.24)));
      if (name === "MACD" || name === "RSI") return Math.max(66, Math.min(92, Math.floor(h * 0.20)));
      return Math.max(54, Math.min(80, Math.floor(h * 0.17)));
    }

    function syncVolumeProfileMainOverlays() {
      try { chart.removeOverlay({ groupId: "kl_vp_overlay" }); } catch (_) {}
      if (!activeIndicators.has("VP")) return;
      const bars = s.candles.map(function (c) {
        return { timestamp: c.time * 1000, open: c.open, high: c.high, low: c.low, close: c.close, volume: c.volume || 0 };
      });
      if (bars.length < 2) return;
      const prof = computeVolumeProfile(bars, 24);
      if (!prof) return;
      const anchorTs = bars[bars.length - 1].timestamp;
      function addVpLevel(price, color, size, dashed, label, textColor) {
        try {
          chart.createOverlay({
            name: "ppVpLine",
            groupId: "kl_vp_overlay",
            paneId: "candle_pane",
            lock: true,
            points: [{ timestamp: anchorTs, value: price }],
            extendData: { color: color, size: size, dashed: dashed, label: label, textColor: textColor || "#0B1220" }
          });
        } catch (_) {}
      }
      addVpLevel(prof.vahPrice, "#94A3B8", 1, true, "VAH " + fmtVpPrice(prof.vahPrice), "#0B1220");
      addVpLevel(prof.valPrice, "#94A3B8", 1, true, "VAL " + fmtVpPrice(prof.valPrice), "#0B1220");
      prof.hvns.slice(0, 2).forEach(function (h) {
        addVpLevel(h.price, "#38BDF8", 1.25, true, "HVN " + fmtVpPrice(h.price), "#0B1220");
      });
      addVpLevel(prof.pocPrice, "#F59E0B", 2, false, "POC " + fmtVpPrice(prof.pocPrice), "#0B1220");
    }

    function enableIndicator(name) {
      if (!ALL_INDICATOR_SET.has(name) || activeIndicators.has(name)) return;
      try {
        if (MAIN_INDICATOR_SET.has(name)) {
          const id = chart.createIndicator({ name: name, paneId: "candle_pane" }, true);
          if (id) activeIndicators.set(name, { id: id, paneId: "candle_pane" });
        } else {
          const paneId = "kl_pane_" + name.toLowerCase();
          const createSpec = { name: name, paneId: paneId };
          if (indicatorParams[name]) createSpec.calcParams = indicatorParams[name].slice();
          const id = chart.createIndicator(createSpec, false);
          if (id) {
            activeIndicators.set(name, { id: id, paneId: paneId });
            try { chart.setPaneOptions({ id: paneId, height: subPaneHeight(name), minHeight: name === "VP" ? 72 : 52 }); } catch (_) {}
            if (name === "VP") syncVolumeProfileMainOverlays();
          }
        }
      } catch (e) {
        console.warn("KLineCharts indicator failed:", name, e && e.message ? e.message : e);
      }
    }

    function setIndicatorCalcParams(name, params) {
      indicatorParams[name] = params.slice();
      saveIndicatorParams();
      if (!activeIndicators.has(name)) {
        enableIndicator(name);
        saveIndicators();
      } else {
        const entry = activeIndicators.get(name);
        try {
          chart.overrideIndicator({ id: entry.id, name: name, calcParams: params.slice() });
        } catch (_) {
          disableIndicator(name);
          enableIndicator(name);
        }
      }
      syncControlsUi();
    }

    function disableIndicator(name) {
      const entry = activeIndicators.get(name);
      if (!entry) return;
      try { chart.removeIndicator({ id: entry.id }); } catch (_) {
        try { chart.removeIndicator({ name: name, paneId: entry.paneId }); } catch (__) {}
      }
      activeIndicators.delete(name);
      if (name === "VP") syncVolumeProfileMainOverlays();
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

    // --- Interactive Draggable Drawing Toolbar, Floating Style Popup & per-symbol persistence ---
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
    const DRAW_STYLE_KEY = "paperpulse.kline.drawStyle.v1";
    const DRAW_COLORS = ["#38BDF8", "#F59E0B", "#22C55E", "#EF4444", "#A855F7", "#EC4899", "#E2E8F0", "#FB923C"];
    const DRAW_WIDTHS = [1, 1.5, 2, 3, 4];

    function sanitizeDrawStyle(raw) {
      const src = raw && typeof raw === "object" ? raw : {};
      const color = typeof src.color === "string" && /^#[0-9a-fA-F]{6}$/.test(src.color) ? src.color : "#38BDF8";
      const size = Number.isFinite(src.size) ? Math.max(1, Math.min(6, src.size)) : 1.5;
      const opacity = Number.isFinite(src.opacity) ? Math.max(0.1, Math.min(1, src.opacity)) : 1;
      const dashed = !!src.dashed;
      return { color: color, size: size, opacity: opacity, dashed: dashed };
    }

    function loadDrawStyle() {
      try {
        const raw = localStorage.getItem(DRAW_STYLE_KEY);
        if (raw) return sanitizeDrawStyle(JSON.parse(raw));
      } catch (_) {}
      return sanitizeDrawStyle(null);
    }

    let drawStyle = loadDrawStyle();
    const overlayStyleMap = new Map();

    function saveDrawStyle() {
      try { localStorage.setItem(DRAW_STYLE_KEY, JSON.stringify(drawStyle)); } catch (_) {}
    }

    function overlayStylesFor(style) {
      const st = sanitizeDrawStyle(style);
      const stroke = rgba(st.color, st.opacity);
      const fill = rgba(st.color, Math.max(0.05, Math.min(0.65, st.opacity * 0.24)));
      const lineStyle = st.dashed ? "dashed" : "solid";
      return {
        point: { color: stroke, borderColor: stroke, activeColor: stroke, activeBorderColor: stroke },
        line: { style: lineStyle, color: stroke, size: st.size, dashedValue: [5, 4] },
        rect: { style: "stroke_fill", color: fill, borderColor: stroke, borderSize: st.size, borderStyle: lineStyle, borderDashedValue: [5, 4] },
        polygon: { style: "fill", color: fill, borderColor: stroke, borderSize: st.size, borderStyle: lineStyle, borderDashedValue: [5, 4] },
        text: { color: "#FFFFFF", backgroundColor: stroke, borderColor: stroke }
      };
    }

    let symbolKey = "";
    let activeDrawTool = null;
    let activeDrawOverlayId = null;
    let selectedUserOverlayId = null;
    let drawingsLocked = false;
    let drawMagnet = false;
    let drawBarOpen = (el.clientHeight || window.innerHeight || 360) >= 260;
    let indPanelOpen = false;
    let stylePopupOpen = false;
    let restoringDrawings = false;
    let userDrawCount = 0;

    function currentEditableStyle() {
      if (selectedUserOverlayId && overlayStyleMap.has(selectedUserOverlayId)) {
        return overlayStyleMap.get(selectedUserOverlayId);
      }
      return drawStyle;
    }

    function updateActiveDrawStyle(patch) {
      const base = currentEditableStyle();
      const next = sanitizeDrawStyle(Object.assign({}, base, patch));
      drawStyle = next;
      saveDrawStyle();
      if (selectedUserOverlayId) {
        overlayStyleMap.set(selectedUserOverlayId, next);
        try {
          chart.overrideOverlay({ id: selectedUserOverlayId, styles: overlayStylesFor(next) });
        } catch (_) {}
        persistUserDrawings();
      } else if (activeDrawOverlayId) {
        overlayStyleMap.set(activeDrawOverlayId, next);
        try {
          chart.overrideOverlay({ id: activeDrawOverlayId, styles: overlayStylesFor(next) });
        } catch (_) {}
      }
      syncControlsUi();
    }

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
              mode: o.mode || "normal",
              style: overlayStyleMap.has(o.id) ? overlayStyleMap.get(o.id) : drawStyle
            };
          });
        userDrawCount = serialized.length;
        localStorage.setItem(drawStorageKey(), JSON.stringify(serialized));
        host.emit("onUserDrawingsChanged", symbolKey, userDrawCount);
      } catch (_) {}
    }

    function makeUserOverlayHandlers(toolName, styleSpec) {
      const chosen = sanitizeDrawStyle(styleSpec || drawStyle);
      return {
        groupId: "user_draw",
        lock: drawingsLocked,
        mode: drawMagnet ? "weak_magnet" : "normal",
        styles: overlayStylesFor(chosen),
        extendData: toolName === "simpleAnnotation" ? "Note" : undefined,
        onDrawEnd: function (ev) {
          activeDrawTool = null;
          activeDrawOverlayId = null;
          if (ev && ev.overlay && ev.overlay.id) {
            selectedUserOverlayId = ev.overlay.id;
            overlayStyleMap.set(ev.overlay.id, chosen);
          }
          persistUserDrawings();
          syncControlsUi();
        },
        onPressedMoveEnd: function () {
          persistUserDrawings();
        },
        onSelected: function (ev) {
          if (ev && ev.overlay && ev.overlay.id) {
            selectedUserOverlayId = ev.overlay.id;
            if (!overlayStyleMap.has(selectedUserOverlayId)) {
              overlayStyleMap.set(selectedUserOverlayId, sanitizeDrawStyle(drawStyle));
            }
            indPanelOpen = false;
            stylePopupOpen = true;
            syncControlsUi();
          }
        },
        onDeselected: function (ev) {
          if (ev && ev.overlay && ev.overlay.id === selectedUserOverlayId) {
            selectedUserOverlayId = null;
            stylePopupOpen = false;
            syncControlsUi();
          }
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
        const chosen = sanitizeDrawStyle(drawStyle);
        const def = Object.assign({ name: toolName }, makeUserOverlayHandlers(toolName, chosen));
        const id = chart.createOverlay(def);
        activeDrawOverlayId = Array.isArray(id) ? id[0] : id;
        if (activeDrawOverlayId) overlayStyleMap.set(activeDrawOverlayId, chosen);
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
        overlayStyleMap.delete(selectedUserOverlayId);
        selectedUserOverlayId = null;
        stylePopupOpen = false;
      } else {
        try {
          const all = chart.getOverlays({ groupId: "user_draw" }) || [];
          if (all.length) {
            const lastId = all[all.length - 1].id;
            chart.removeOverlay({ id: lastId });
            overlayStyleMap.delete(lastId);
          }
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
      stylePopupOpen = false;
      overlayStyleMap.clear();
      try { chart.removeOverlay({ groupId: "user_draw" }); } catch (_) {}
      persistUserDrawings();
      syncControlsUi();
    }

    function restoreUserDrawings() {
      restoringDrawings = true;
      try {
        chart.removeOverlay({ groupId: "user_draw" });
        overlayStyleMap.clear();
        const raw = localStorage.getItem(drawStorageKey());
        if (!raw) {
          userDrawCount = 0;
          return;
        }
        const saved = JSON.parse(raw);
        if (!Array.isArray(saved)) return;
        saved.forEach(function (item) {
          if (!item || !item.name || !Array.isArray(item.points) || !item.points.length) return;
          const savedStyle = sanitizeDrawStyle(item.style || drawStyle);
          const def = Object.assign(
            {
              name: item.name,
              points: item.points,
              lock: !!item.lock || drawingsLocked,
              mode: item.mode || "normal"
            },
            makeUserOverlayHandlers(item.name, savedStyle)
          );
          if (item.extendData !== undefined) def.extendData = item.extendData;
          try {
            const id = chart.createOverlay(def);
            const resolvedId = Array.isArray(id) ? id[0] : id;
            if (resolvedId) overlayStyleMap.set(resolvedId, savedStyle);
          } catch (_) {}
        });
        userDrawCount = saved.length;
      } catch (_) {
      } finally {
        restoringDrawings = false;
      }
    }

    // --- On-chart TradingView-style UI (Top-right controls + Indicator Picker + Left Drawing Bar + Floating Style Popup) ---
    const root = el.parentElement || document.body;
    ["kl-topbar", "kl-ind-panel", "kl-draw-toolbar", "kl-draw-style-popup"].forEach(function (id) {
      const old = document.getElementById(id);
      if (old) old.remove();
    });

    const topBar = document.createElement("div");
    topBar.id = "kl-topbar";

    const macdQuickBtn = document.createElement("button");
    macdQuickBtn.type = "button";
    macdQuickBtn.setAttribute("data-action", "quick-macd");
    macdQuickBtn.textContent = "MACD";
    macdQuickBtn.title = "Toggle MACD histogram & signal sub-pane";
    macdQuickBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      toggleIndicator("MACD", true);
    });

    const rsiQuickBtn = document.createElement("button");
    rsiQuickBtn.type = "button";
    rsiQuickBtn.setAttribute("data-action", "quick-rsi");
    rsiQuickBtn.textContent = "RSI";
    rsiQuickBtn.title = "Toggle RSI overbought/oversold sub-pane";
    rsiQuickBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      toggleIndicator("RSI", true);
    });

    const indBtn = document.createElement("button");
    indBtn.type = "button";
    indBtn.setAttribute("data-action", "indicators");
    indBtn.title = "Indicators & Sub-panes";
    indBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      indPanelOpen = !indPanelOpen;
      if (indPanelOpen) stylePopupOpen = false;
      syncControlsUi();
    });

    const drawToggleBtn = document.createElement("button");
    drawToggleBtn.type = "button";
    drawToggleBtn.setAttribute("data-action", "draw-toggle");
    drawToggleBtn.title = "Toggle Drawing Toolbar";
    drawToggleBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      drawBarOpen = !drawBarOpen;
      if (!drawBarOpen) {
        cancelActiveDrawTool();
        stylePopupOpen = false;
      }
      applyAppearance();
      syncControlsUi();
    });

    topBar.appendChild(macdQuickBtn);
    topBar.appendChild(rsiQuickBtn);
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

    function addParamSection(titleText, indName, presets) {
      const sec = document.createElement("div");
      sec.className = "kl-ind-sec";
      sec.textContent = titleText;
      const grid = document.createElement("div");
      grid.className = "kl-ind-grid";
      presets.forEach(function (preset) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "kl-ind-chip";
        b.textContent = preset.label;
        b.setAttribute("data-param-ind", indName);
        b.setAttribute("data-param-val", preset.params.join(","));
        b.addEventListener("click", function (e) {
          e.stopPropagation();
          setIndicatorCalcParams(indName, preset.params);
        });
        grid.appendChild(b);
      });
      indPanel.appendChild(sec);
      indPanel.appendChild(grid);
    }

    addIndSection("Quick Presets", INDICATOR_PRESETS, true);
    addIndSection("Main Chart Overlays", MAIN_INDICATORS, false);
    addIndSection("Separate Sub-Panes", SUB_INDICATORS, false);
    addParamSection("MACD Parameters (Fast, Slow, Signal)", "MACD", MACD_PARAM_PRESETS);
    addParamSection("RSI Period & Overbought / Oversold", "RSI", RSI_PARAM_PRESETS);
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

    // Style customization trigger button with live color dot
    const styleBtn = document.createElement("button");
    styleBtn.type = "button";
    styleBtn.setAttribute("data-action", "style");
    styleBtn.title = "Customize line thickness, color, style & opacity";
    const styleDot = document.createElement("span");
    styleDot.className = "kl-style-dot";
    const styleLbl = document.createElement("span");
    styleLbl.textContent = "Sty";
    styleBtn.appendChild(styleDot);
    styleBtn.appendChild(styleLbl);
    styleBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      stylePopupOpen = !stylePopupOpen;
      if (stylePopupOpen) indPanelOpen = false;
      syncControlsUi();
    });
    drawBar.appendChild(styleBtn);

    const magBtn = addDrawBtn("Mag", "Magnet snap to OHLC", { "data-action": "magnet" }, function () {
      drawMagnet = !drawMagnet;
    });
    addDrawBtn("Del", "Delete selected or last drawing", { "data-action": "delete" }, deleteSelectedOrLastDrawing);
    const lockBtn = addDrawBtn("Lock", "Lock / unlock drawings", { "data-action": "lock" }, toggleDrawingsLock);
    addDrawBtn("Clear", "Remove all drawings", { "data-action": "clear" }, clearUserDrawings);
    drawBar.style.display = "flex";
    root.appendChild(drawBar);

    // Floating drawing customization popup (color, thickness, dash style, opacity)
    const stylePopup = document.createElement("div");
    stylePopup.id = "kl-draw-style-popup";
    stylePopup.setAttribute("role", "dialog");
    stylePopup.setAttribute("aria-label", "Drawing Style Customization");
    stylePopup.addEventListener("click", function (e) { e.stopPropagation(); });

    const dspHdr = document.createElement("div");
    dspHdr.className = "kl-dsp-hdr";
    const dspTitleWrap = document.createElement("div");
    dspTitleWrap.style.display = "flex";
    dspTitleWrap.style.alignItems = "center";
    dspTitleWrap.style.gap = "6px";
    const dspTitle = document.createElement("span");
    dspTitle.textContent = "Drawing Style";
    const dspTarget = document.createElement("span");
    dspTarget.className = "kl-dsp-target";
    dspTitleWrap.appendChild(dspTitle);
    dspTitleWrap.appendChild(dspTarget);
    const dspClose = document.createElement("button");
    dspClose.type = "button";
    dspClose.className = "kl-ind-close";
    dspClose.textContent = "×";
    dspClose.title = "Close";
    dspClose.addEventListener("click", function () { stylePopupOpen = false; syncControlsUi(); });
    dspHdr.appendChild(dspTitleWrap);
    dspHdr.appendChild(dspClose);
    stylePopup.appendChild(dspHdr);

    // Color swatches row
    const colorRow = document.createElement("div");
    colorRow.className = "kl-dsp-row";
    const colorLbl = document.createElement("div");
    colorLbl.className = "kl-dsp-lbl";
    colorLbl.textContent = "Color";
    const swatchesWrap = document.createElement("div");
    swatchesWrap.className = "kl-dsp-swatches";
    DRAW_COLORS.forEach(function (hex) {
      const sw = document.createElement("button");
      sw.type = "button";
      sw.className = "kl-dsp-swatch";
      sw.style.background = hex;
      sw.setAttribute("data-color", hex);
      sw.title = hex;
      sw.addEventListener("click", function (e) {
        e.stopPropagation();
        updateActiveDrawStyle({ color: hex });
      });
      swatchesWrap.appendChild(sw);
    });
    colorRow.appendChild(colorLbl);
    colorRow.appendChild(swatchesWrap);
    stylePopup.appendChild(colorRow);

    // Line thickness row
    const widthRow = document.createElement("div");
    widthRow.className = "kl-dsp-row";
    const widthLbl = document.createElement("div");
    widthLbl.className = "kl-dsp-lbl";
    widthLbl.textContent = "Thickness";
    const widthsWrap = document.createElement("div");
    widthsWrap.className = "kl-dsp-chips";
    DRAW_WIDTHS.forEach(function (w) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "kl-dsp-chip";
      btn.textContent = w + "px";
      btn.setAttribute("data-width", String(w));
      btn.addEventListener("click", function (e) {
        e.stopPropagation();
        updateActiveDrawStyle({ size: w });
      });
      widthsWrap.appendChild(btn);
    });
    widthRow.appendChild(widthLbl);
    widthRow.appendChild(widthsWrap);
    stylePopup.appendChild(widthRow);

    // Line style (Solid / Dashed) row
    const dashRow = document.createElement("div");
    dashRow.className = "kl-dsp-row";
    const dashLbl = document.createElement("div");
    dashLbl.className = "kl-dsp-lbl";
    dashLbl.textContent = "Line Style";
    const dashWrap = document.createElement("div");
    dashWrap.className = "kl-dsp-chips";
    [["solid", "Solid", false], ["dashed", "Dashed", true]].forEach(function (item) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "kl-dsp-chip";
      btn.textContent = item[1];
      btn.setAttribute("data-dash", item[0]);
      btn.addEventListener("click", function (e) {
        e.stopPropagation();
        updateActiveDrawStyle({ dashed: item[2] });
      });
      dashWrap.appendChild(btn);
    });
    dashRow.appendChild(dashLbl);
    dashRow.appendChild(dashWrap);
    stylePopup.appendChild(dashRow);

    // Opacity slider row
    const opRow = document.createElement("div");
    opRow.className = "kl-dsp-row";
    const opLbl = document.createElement("div");
    opLbl.className = "kl-dsp-lbl";
    const opText = document.createElement("span");
    opText.textContent = "Opacity";
    const opVal = document.createElement("span");
    opLbl.appendChild(opText);
    opLbl.appendChild(opVal);
    const opRange = document.createElement("input");
    opRange.type = "range";
    opRange.className = "kl-dsp-range";
    opRange.min = "10";
    opRange.max = "100";
    opRange.step = "5";
    opRange.addEventListener("input", function (e) {
      e.stopPropagation();
      const pct = Math.max(10, Math.min(100, Number(opRange.value) || 100));
      updateActiveDrawStyle({ opacity: pct / 100 });
    });
    opRow.appendChild(opLbl);
    opRow.appendChild(opRange);
    stylePopup.appendChild(opRow);
    root.appendChild(stylePopup);

    function syncControlsUi() {
      const count = activeIndicators.size;
      macdQuickBtn.classList.toggle("active", activeIndicators.has("MACD"));
      rsiQuickBtn.classList.toggle("active", activeIndicators.has("RSI"));
      indBtn.textContent = count > 0 ? ("fx " + count) : "fx Indicators";
      indBtn.classList.toggle("active", indPanelOpen);
      indPanel.classList.toggle("open", indPanelOpen);

      drawToggleBtn.textContent = activeDrawTool ? "✎ Drawing" : "✎ Draw";
      drawToggleBtn.classList.toggle("active", drawBarOpen || !!activeDrawTool);
      drawBar.classList.toggle("collapsed", !drawBarOpen);

      const st = currentEditableStyle();
      styleDot.style.background = st.color;
      styleDot.style.opacity = String(st.opacity);
      styleBtn.classList.toggle("active", stylePopupOpen);
      stylePopup.classList.toggle("open", stylePopupOpen);
      dspTarget.textContent = selectedUserOverlayId ? "Selected" : "Default";
      Array.prototype.forEach.call(swatchesWrap.querySelectorAll("button[data-color]"), function (sw) {
        sw.classList.toggle("active", sw.getAttribute("data-color").toLowerCase() === st.color.toLowerCase());
      });
      Array.prototype.forEach.call(widthsWrap.querySelectorAll("button[data-width]"), function (wb) {
        wb.classList.toggle("active", Number(wb.getAttribute("data-width")) === st.size);
      });
      Array.prototype.forEach.call(dashWrap.querySelectorAll("button[data-dash]"), function (db) {
        const want = db.getAttribute("data-dash") === "dashed";
        db.classList.toggle("active", want === !!st.dashed);
      });
      const opPct = Math.round(st.opacity * 100);
      opRange.value = String(opPct);
      opVal.textContent = opPct + "%";

      Array.prototype.forEach.call(indPanel.querySelectorAll("button[data-ind]"), function (b) {
        b.classList.toggle("active", activeIndicators.has(b.getAttribute("data-ind")));
      });
      Array.prototype.forEach.call(indPanel.querySelectorAll("button[data-param-ind]"), function (b) {
        const indName = b.getAttribute("data-param-ind");
        const cur = (indicatorParams[indName] || []).join(",");
        b.classList.toggle("active", cur === b.getAttribute("data-param-val"));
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
      if (activeIndicators.has("VP")) syncVolumeProfileMainOverlays();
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
      if (indPanelOpen || stylePopupOpen) {
        indPanelOpen = false;
        stylePopupOpen = false;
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
