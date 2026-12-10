package com.example.ui.screens.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The verdict on `window.PaperPulseHealth()`: when a web chart counts as blank and the app falls
 * back to the native one. The inputs are what the shared chart page returns, checked in a browser
 * for every library: 8 sampled colours once painted, 0 before the first frame.
 */
class ChartHealthTest {

    private fun health(
        built: Boolean = true, w: Int = 400, h: Int = 520, canvases: Int = 7, colours: Int = 8,
        bars: String = "200", errors: String = "[]"
    ) = """{"engine":"lightweight","built":$built,"w":$w,"h":$h,"canvases":$canvases,""" +
        """"colours":$colours,"bars":$bars,"chrome":"131.0.6778.39","errors":$errors}"""

    @Test
    fun `a painted chart is healthy`() {
        val v = judgeChartHealth(health(), expectBars = true, viewWidth = 1080, viewHeight = 1400)
        assertNull(v.failure)
        assertTrue(v.summary.startsWith("OK"))
        assertTrue("the WebView version is reported", v.summary.contains("WebView 131.0.6778.39"))
    }

    @Test
    fun `a page whose script never ran falls back`() {
        listOf(null, "null", "", "not json").forEach {
            assertNotNull(it, judgeChartHealth(it, expectBars = true, viewWidth = 1080, viewHeight = 1400).failure)
        }
    }

    @Test
    fun `a chart with no size, or that painted nothing, falls back`() {
        assertNotNull(judgeChartHealth(health(w = 0, h = 0), true, 1080, 0).failure)
        assertNotNull(judgeChartHealth(health(colours = 0), true, 1080, 1400).failure)
        assertNotNull(judgeChartHealth(health(canvases = 0, colours = 0, bars = "null"), true, 1080, 1400).failure)
        assertNotNull(judgeChartHealth(health(built = false), true, 1080, 1400).failure)
    }

    @Test
    fun `an empty chart is not failed for having nothing to draw`() {
        assertNull(judgeChartHealth(health(colours = 1, bars = "0"), expectBars = false, viewWidth = 1080, viewHeight = 1400).failure)
    }

    @Test
    fun `the last script error is part of the reason`() {
        val v = judgeChartHealth(health(colours = 0, errors = """["TypeError: x is not a function @chart.html:812"]"""), true, 1080, 1400)
        assertEquals("the chart drew nothing: TypeError: x is not a function @chart.html:812", v.failure)
    }

    @Test
    fun `the shared page provides the health check and records errors from the start`() {
        val html = listOf(File("../web/shared/chart.html"), File("web/shared/chart.html")).first { it.exists() }.readText()
        assertTrue(html.contains("window.PaperPulseHealth = function"))
        assertTrue(
            "error capture must come before the library script, to catch it failing to load",
            html.indexOf("window.__ppErrors = []") in 0 until html.indexOf("lightweight-charts.standalone.production.js\"></script>")
        )
    }
}
