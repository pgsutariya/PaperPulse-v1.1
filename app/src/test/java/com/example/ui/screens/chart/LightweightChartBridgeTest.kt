package com.example.ui.screens.chart

import com.example.domain.signal.Candle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

class LightweightChartBridgeTest {

    @Test
    fun `bridge updates CrosshairState flow and dispatches tap, drag, click, and range callbacks`() {
        var clicked: ChartClickEvent? = null
        var tappedPrice: Double? = null
        var draggedDy: Double? = null
        var visibleRange: VisibleLogicalRange? = null
        var readyCalled = false

        val bridge = PaperPulseBridgeImpl(
            onChartClickCallback = { clicked = it },
            onLastPriceLabelTappedCallback = { tappedPrice = it },
            onLastPriceLabelDraggedCallback = { draggedDy = it },
            onVisibleRangeChangedCallback = { visibleRange = it },
            onChartReadyCallback = { readyCalled = true }
        )

        bridge.onCrosshairMove(
            time = 1738400000.0,
            open = 2450.0,
            high = 2465.5,
            low = 2448.0,
            close = 2462.25,
            volume = 125_000.0,
            isHovering = true
        )
        val state = bridge.crosshairState.value
        assertTrue(state.hasData)
        assertTrue(state.isHovering)
        assertTrue(state.isBullish)
        assertEquals(1738400000L, state.timeSec)
        assertEquals(2462.25, state.close, 1e-6)
        assertEquals(125_000.0, state.volume, 1e-6)

        bridge.onChartClick(142.5, 88.0, 2460.75, 1738400000.0)
        assertEquals(2460.75, clicked!!.price, 1e-6)
        assertEquals(142.5f, clicked!!.x, 1e-4f)

        bridge.onLastPriceLabelTapped(2462.25)
        assertEquals(2462.25, tappedPrice!!, 1e-6)

        bridge.onLastPriceLabelDragged(-18.5)
        assertEquals(-18.5, draggedDy!!, 1e-6)

        bridge.onVisibleRangeChanged(10.0, 95.5)
        assertEquals(10.0, visibleRange!!.from, 1e-6)
        assertEquals(95.5, visibleRange!!.to, 1e-6)

        bridge.onChartReady()
        assertTrue(readyCalled)
    }

    @Test
    fun `candlesJson deduplicates colliding timestamps and sorts strictly ascending`() {
        val t1 = Instant.ofEpochSecond(1_700_000_300L)
        val t2 = Instant.ofEpochSecond(1_700_000_000L)
        val candles = listOf(
            Candle(t1, 100.0, 102.0, 99.0, 101.0, 500.0),
            Candle(t2, 95.0, 98.0, 94.0, 97.0, 300.0),
            Candle(t1, 100.0, 103.0, 99.0, 102.5, 650.0) // duplicate timestamp — latest wins
        )

        val encoded = LightweightChartJsCommands.candlesJson(candles)
        val arr = Json.parseToJsonElement(encoded).jsonArray
        assertEquals(2, arr.size)
        assertEquals(1_700_000_000L, arr[0].jsonObject["time"]!!.jsonPrimitive.content.toLong())
        assertEquals(1_700_000_300L, arr[1].jsonObject["time"]!!.jsonPrimitive.content.toLong())
        assertEquals(102.5, arr[1].jsonObject["close"]!!.jsonPrimitive.content.toDouble(), 1e-6)
    }

    @Test
    fun `JS command builders emit valid PaperPulse API invocations`() {
        val priceLineJs = LightweightChartJsCommands.addPriceLineJs(
            ChartPriceLineSpec(id = "sl_1", price = 2410.5, colorHex = "#EF5350", title = "SL")
        )
        assertTrue(priceLineJs.contains("window.PaperPulse.addPriceLine"))
        assertTrue(priceLineJs.contains("2410.5"))

        val zoneJs = LightweightChartJsCommands.addZoneBoxJs(
            ChartZoneBoxSpec(
                id = "czc_1",
                high = 2475.0,
                low = 2460.0,
                startTimeSec = 1_700_000_000L,
                endTimeSec = 1_700_003_600L,
                colorHex = "#26A69A",
                label = "CZC Demand"
            )
        )
        assertTrue(zoneJs.contains("window.PaperPulse.addZoneBox"))
        assertTrue(zoneJs.contains("CZC Demand"))
        assertTrue(LightweightChartJsCommands.clearOverlaysJs().contains("clearOverlays()"))
        assertTrue(LightweightChartJsCommands.fitContentJs().contains("fitContent()"))
        assertTrue(LightweightChartJsCommands.setVisibleRangeJs(10.0, 50.0).contains("setVisibleRange(10.0, 50.0)"))
    }

    @Test
    fun `chart html asset exists and defines required PaperPulse API and last-price hit target`() {
        val candidates = listOf(
            File("src/main/assets/chart.html"),
            File("app/src/main/assets/chart.html")
        )
        val htmlFile = candidates.firstOrNull { it.exists() }
        assertTrue("app/src/main/assets/chart.html must exist", htmlFile != null)
        val html = htmlFile!!.readText()

        // Relative script load
        assertTrue(html.contains("lightweight-charts.standalone.production.js"))
        // Required window.PaperPulse methods
        listOf(
            "setCandles",
            "setSMA20",
            "setVolume",
            "addPriceLine",
            "addZoneBox",
            "clearOverlays",
            "fitContent",
            "setVisibleRange"
        ).forEach { method ->
            assertTrue("chart.html missing window.PaperPulse.$method", html.contains(method))
        }
        // Required bridge hooks
        assertTrue(html.contains("subscribeClick"))
        assertTrue(html.contains("subscribeCrosshairMove"))
        assertTrue(html.contains("subscribeVisibleLogicalRangeChange"))
        assertTrue(html.contains("last-price-hit"))
        assertTrue(html.contains("onLastPriceLabelTapped"))
        assertTrue(html.contains("onLastPriceLabelDragged"))
        assertFalse(html.contains("local.properties"))
    }

    private fun asset(name: String): File? =
        listOf(File("src/main/assets/$name"), File("app/src/main/assets/$name")).firstOrNull { it.exists() }

    @Test
    fun `chart html exposes every command the Kotlin side sends and reports ready or failed`() {
        val html = asset("chart.html")!!.readText()
        listOf(
            "setRenkoTrail", "setSeriesVisibility", "setLineOverlays", "setMarkers", "setTheme",
            "setChartStyle", "setLogScale", "setMagnet", "setTimeZone", "setWatermark"
        ).forEach { method ->
            assertTrue("chart.html missing window.PaperPulse.$method", html.contains("$method: function"))
        }
        // The host falls back to the native canvas on either signal; both must exist.
        assertTrue(html.contains("\"onChartReady\""))
        assertTrue(html.contains("\"onChartFailed\""))
    }

    @Test
    fun `chart html runs only the bundled library and loads nothing remote`() {
        // The page holds a native bridge, so remote script would run with it in scope. The old page
        // fell back to unpkg and jsDelivr when the bundle was missing; there is no fallback now —
        // a missing bundle is a reported failure, and the app draws its native chart instead.
        val html = asset("chart.html")!!.readText()
        assertFalse(html.contains("unpkg.com"))
        assertFalse(html.contains("jsdelivr"))
        assertFalse(Regex("<script[^>]+src=[\"']https?://").containsMatchIn(html))
        val csp = Regex("script-src([^;]*);").find(html)!!.groupValues[1]
        assertFalse("script-src must not allow a remote host: $csp", csp.contains("http"))
    }

    @Test
    fun `the bundled library is Lightweight Charts v5 and its licence terms ship with it`() {
        val bundle = asset("lightweight-charts.standalone.production.js")!!.readText()
        assertTrue(bundle.contains("TradingView Lightweight Charts™ v5.3.0"))
        assertTrue(bundle.contains("window.LightweightCharts="))

        // Apache-2.0: the NOTICE and a copy of the licence travel with the redistributed file, and
        // the README asks for a visible link to tradingview.com, which the attribution logo gives.
        val notice = asset("LIGHTWEIGHT_CHARTS_NOTICE.txt")!!.readText()
        assertTrue(notice.contains("TradingView Lightweight Charts"))
        assertTrue(notice.contains("https://www.tradingview.com/"))
        assertTrue(asset("LIGHTWEIGHT_CHARTS_LICENSE.txt")!!.readText().contains("Apache License"))
        assertTrue(asset("chart.html")!!.readText().contains("attributionLogo: true"))
    }

    @Test
    fun `bridge status starts loading, follows the page, and a new page starts over`() {
        val bridge = PaperPulseBridgeImpl()
        assertEquals(ChartRenderStatus.LOADING, bridge.status.value)
        bridge.onChartReady()
        assertEquals(ChartRenderStatus.READY, bridge.status.value)

        // A remembered bridge outlives its WebView; the next page must not inherit READY.
        bridge.resetForNewPage()
        assertEquals(ChartRenderStatus.LOADING, bridge.status.value)

        bridge.onChartFailed("Lightweight Charts did not load")
        assertEquals(ChartRenderStatus.FAILED, bridge.status.value)
        // A late ready from a page that already failed must not flip it back.
        bridge.onChartReady()
        assertEquals(ChartRenderStatus.FAILED, bridge.status.value)
    }

    @Test
    fun `lineSeriesJson keeps interior gaps and trims the ends`() {
        val base = 1_700_000_000L
        val candles = (0 until 6).map { i ->
            Candle(Instant.ofEpochSecond(base + i * 60L), 1.0, 2.0, 0.5, 1.5, 10.0)
        }
        // A Renko-style trail: absent, present, absent, present, absent.
        val values = listOf(null, 10.0, null, 12.0, 13.0, null)
        val arr = Json.parseToJsonElement(LightweightChartJsCommands.lineSeriesJson(candles, values)).jsonArray
        assertEquals("leading and trailing nulls trimmed", 4, arr.size)
        assertEquals(base + 60L, arr[0].jsonObject["time"]!!.jsonPrimitive.content.toLong())
        // The interior null survives as a gap, so the chart does not draw 10 -> 12 straight across.
        assertEquals("null", arr[1].jsonObject["value"].toString())
        assertEquals(12.0, arr[2].jsonObject["value"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }

    @Test
    fun `new command builders quote their arguments and target the right methods`() {
        assertEquals(
            "window.PaperPulse && window.PaperPulse.setTheme(\"light\");",
            LightweightChartJsCommands.setThemeJs(isDark = false)
        )
        assertTrue(LightweightChartJsCommands.setChartStyleJs(LightweightChartStyle.HOLLOW).contains("setChartStyle(\"hollow\")"))
        assertTrue(LightweightChartJsCommands.setLogScaleJs(true).contains("setLogScale(true)"))
        assertTrue(LightweightChartJsCommands.setMagnetJs(false).contains("setMagnet(false)"))
        assertTrue(LightweightChartJsCommands.setTimeZoneJs("Asia/Kolkata").contains("setTimeZone(\"Asia/Kolkata\")"))

        // A watermark is user-visible text: a quote in it must not break out of the JS string.
        val wm = LightweightChartJsCommands.setWatermarkJs("M&M \"15m\" ');alert(1)//")
        assertTrue(wm.contains("\\\"15m\\\""))
        assertFalse(wm.contains("\"15m\");"))

        val priceLine = LightweightChartJsCommands.addPriceLineJs(
            ChartPriceLineSpec("cam_PP", 24750.0, "#94A3B8", "Cam PP", lineStyle = LINE_STYLE_SOLID, lineWidth = 9)
        )
        assertTrue("style and clamped width passed through", priceLine.endsWith(", 0, 4);"))
    }

    @Test
    fun `markers are sorted by time and carry their price`() {
        val json = LightweightChartJsCommands.markersJson(
            listOf(
                ChartMarkerSpec(timeSec = 300L, colorHex = "#00E676", price = 101.5, text = "TP"),
                ChartMarkerSpec(timeSec = 100L, colorHex = "#2962FF", price = 99.0, text = "BUY"),
                ChartMarkerSpec(timeSec = 0L, colorHex = "#000000")
            )
        )
        val arr = Json.parseToJsonElement(json).jsonArray
        assertEquals("a marker with no time is dropped", 2, arr.size)
        assertEquals(100L, arr[0].jsonObject["time"]!!.jsonPrimitive.content.toLong())
        assertEquals(101.5, arr[1].jsonObject["price"]!!.jsonPrimitive.content.toDouble(), 1e-9)
    }
}
