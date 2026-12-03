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
        // Required chart options & bridge hooks
        assertTrue(html.contains("#0B0E11"))
        assertTrue(html.contains("#D1D4DC"))
        assertTrue(html.contains("#2A2E39"))
        assertTrue(html.contains("subscribeClick"))
        assertTrue(html.contains("subscribeCrosshairMove"))
        assertTrue(html.contains("subscribeVisibleLogicalRangeChange"))
        assertTrue(html.contains("last-price-hit"))
        assertTrue(html.contains("onLastPriceLabelTapped"))
        assertTrue(html.contains("onLastPriceLabelDragged"))
        assertFalse(html.contains("local.properties"))
    }
}
