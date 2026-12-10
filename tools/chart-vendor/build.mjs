// Builds every third-party chart engine the app and the web app ship, from the exact versions
// pinned in package.json / package-lock.json (npm verifies each tarball's sha512 on install).
//
//   cd tools/chart-vendor && npm ci && npm run build
//
// Outputs:
//   web/shared/                 the chart page's own files, shared by app and web
//   web/shared/engines/         one browser bundle + licence files per engine
//   web/vendor/                 web-only libraries (TanStack Table)
//
// The Android app packages web/shared as an assets directory, so it ships byte-for-byte the files
// the web app serves.
import { build } from "esbuild";
import { copyFileSync, mkdirSync, readFileSync, writeFileSync, existsSync, statSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, "../..");
const nm = join(here, "node_modules");
const shared = join(root, "web/shared");
const engines = join(shared, "engines");
const webVendor = join(root, "web/vendor");
for (const d of [shared, engines, webVendor]) mkdirSync(d, { recursive: true });

const version = (pkg) => JSON.parse(readFileSync(join(nm, pkg, "package.json"), "utf8")).version;
const copy = (from, to) => { copyFileSync(from, to); return to; };
const licence = (pkg, dir, prefix) => {
  for (const name of ["LICENSE", "LICENSE.txt", "LICENSE.md", "NOTICE", "NOTICE.txt"]) {
    const f = join(nm, pkg, name);
    if (existsSync(f)) copy(f, join(dir, `${prefix}_${name.replace(/\.(txt|md)$/, "")}.txt`));
  }
};
const iife = async (entry, outfile, globalName, extra = {}) => {
  await build({
    entryPoints: [join(here, "entries", entry)],
    outfile,
    bundle: true,
    format: "iife",
    globalName,
    minify: true,
    target: "es2020",
    legalComments: "inline",
    logLevel: "warning",
    ...extra
  });
  return outfile;
};

const outputs = [];

// TradingView Lightweight Charts — the default engine.
outputs.push(copy(join(nm, "lightweight-charts/dist/lightweight-charts.standalone.production.js"),
  join(shared, "lightweight-charts.standalone.production.js")));

// Candlekit — interactive drawing tools and ruler on top of Lightweight Charts.
outputs.push(await iife("candlekit.js", join(engines, "candlekit.iife.js"), "CandleKit", {
  alias: { "lightweight-charts": join(here, "entries/lwc-global-shim.cjs") }
}));
licence("@getcandlekit/charts", engines, "CANDLEKIT");

// KLineCharts.
outputs.push(await iife("klinecharts.js", join(engines, "klinecharts.iife.js"), "klinecharts"));
licence("klinecharts", engines, "KLINECHARTS");

// openalgo-charts — its own classic-script build, used as shipped.
outputs.push(copy(join(nm, "openalgo-charts/dist/openalgo-charts.standalone.js"),
  join(engines, "openalgo-charts.standalone.js")));
licence("openalgo-charts", engines, "OPENALGO_CHARTS");

// Apache ECharts — trimmed build.
outputs.push(await iife("echarts.js", join(engines, "echarts.custom.iife.js"), "echarts"));
licence("echarts", engines, "ECHARTS");

// uPlot — its own IIFE build and stylesheet, used as shipped.
outputs.push(copy(join(nm, "uplot/dist/uPlot.iife.min.js"), join(engines, "uplot.iife.min.js")));
outputs.push(copy(join(nm, "uplot/dist/uPlot.min.css"), join(engines, "uplot.min.css")));
licence("uplot", engines, "UPLOT");

// TanStack Table — web only.
outputs.push(await iife("tanstack-table.js", join(webVendor, "tanstack-table-core.iife.js"), "TanStackTable"));
licence("@tanstack/table-core", webVendor, "TANSTACK_TABLE");

const manifest = {
  generatedBy: "tools/chart-vendor/build.mjs",
  versions: Object.fromEntries(
    ["lightweight-charts", "@getcandlekit/charts", "klinecharts", "openalgo-charts", "echarts", "uplot", "@tanstack/table-core"]
      .map((p) => [p, version(p)])
  ),
  files: Object.fromEntries(outputs.map((f) => [f.slice(root.length + 1), statSync(f).size]))
};
writeFileSync(join(shared, "engines/VERSIONS.json"), JSON.stringify(manifest, null, 2) + "\n");
console.log(JSON.stringify(manifest, null, 2));
