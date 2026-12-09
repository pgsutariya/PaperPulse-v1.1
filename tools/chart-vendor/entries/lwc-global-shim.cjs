// Candlekit imports from "lightweight-charts". Pointing that import here makes it use the copy the
// chart page already loaded (window.LightweightCharts) instead of bundling a second one: two
// copies of the library would have two separate chart registries, and Candlekit's primitives
// would attach to a chart its own copy never created.
module.exports = globalThis.LightweightCharts;
