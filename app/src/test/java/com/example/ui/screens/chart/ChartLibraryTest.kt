package com.example.ui.screens.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The chart-library setting, and the things that must stay in step with it.
 *
 * Four places name the libraries: [ChartLibrary] in the app, the engine switch in the shared chart
 * page, the adapters file, and the web app's own list. They are separate files in two languages, so
 * nothing but a test notices when one gains a library the others do not know — and the symptom is
 * an engine that silently falls back to Lightweight Charts or the native canvas.
 */
class ChartLibraryTest {

    private fun shared(name: String): File =
        listOf(File("../web/shared/$name"), File("web/shared/$name")).first { it.exists() || it.parentFile?.exists() == true }

    private fun web(name: String): File =
        listOf(File("../web/$name"), File("web/$name")).first { it.exists() }

    private val chartHtml by lazy { shared("chart.html").readText() }
    private val adapters by lazy { shared("engines/adapters.js").readText() }

    /** Engines implemented by the adapters file rather than inline in chart.html. */
    private val adapterEngines = setOf("klinecharts", "openalgo", "echarts", "uplot")

    @Test
    fun `a stored name maps back to its library, and anything else to the default`() {
        ChartLibrary.entries.forEach { assertEquals(it, ChartLibrary.fromStored(it.name)) }
        assertEquals(ChartLibrary.LIGHTWEIGHT, ChartLibrary.fromStored(null))
        assertEquals("removed Candlekit-only entry migrates cleanly into default Lightweight", ChartLibrary.LIGHTWEIGHT, ChartLibrary.fromStored("LIGHTWEIGHT_CANDLEKIT"))
        assertEquals("a library removed in a later version must not crash", ChartLibrary.LIGHTWEIGHT, ChartLibrary.fromStored("HIGHCHARTS"))
    }

    @Test
    fun `engine ids are unique and the page loads by fragment`() {
        val ids = ChartLibrary.entries.map { it.engineId }
        assertEquals(ids.size, ids.toSet().size)
        // A query string on file:///android_asset is not reliable across WebViews; a fragment is.
        assertEquals(
            "file:///android_asset/chart.html#engine=klinecharts",
            LightweightChartJsCommands.pageUrl(ChartLibrary.KLINECHARTS)
        )
        assertTrue(chartHtml.contains("location.hash"))
    }

    @Test
    fun `every web library is one the shared page can actually start`() {
        ChartLibrary.entries.filter { it != ChartLibrary.NATIVE }.forEach { lib ->
            val id = lib.engineId
            if (id in adapterEngines) {
                assertTrue("chart.html does not route $id to an adapter", Regex("""\b$id: \{ scripts:""").containsMatchIn(chartHtml))
                assertTrue("adapters.js has no adapter for $id", adapters.contains("registry.$id = function"))
            } else {
                assertTrue("$id is neither an adapter nor handled inline", id == "lightweight")
            }
        }
        assertTrue("Candlekit should boot inside default TradingView Lightweight Charts", chartHtml.contains("""engineId === "lightweight" || engineId === "lightweight-candlekit""""))
        assertTrue("KLineCharts should expose the on-chart indicator picker", adapters.contains("kl-ind-panel"))
        assertTrue("KLineCharts should expose the interactive drawing toolbar", adapters.contains("kl-draw-toolbar"))
        assertTrue("KLineCharts should expose the floating drawing style customization popup", adapters.contains("kl-draw-style-popup") && chartHtml.contains("#kl-draw-style-popup"))
        assertTrue("KLineCharts should register the Volume Profile (VP) sub-pane with POC & HVN", adapters.contains("computeVolumeProfile") && adapters.contains("""name: "VP""""))
    }

    @Test
    fun `every bundle the page loads ships, with its licence`() {
        Regex("""engines/[A-Za-z0-9._-]+\.(js|css)""").findAll(chartHtml).map { it.value }.toSet().forEach { path ->
            assertTrue("$path is referenced by chart.html but not shipped", shared(path).exists())
        }
        mapOf(
            "KLINECHARTS" to "klinecharts.iife.js",
            "OPENALGO_CHARTS" to "openalgo-charts.standalone.js",
            "ECHARTS" to "echarts.custom.iife.js",
            "UPLOT" to "uplot.iife.min.js",
            "CANDLEKIT" to "candlekit.iife.js"
        ).forEach { (prefix, bundle) ->
            assertTrue("$bundle missing", shared("engines/$bundle").exists())
            assertTrue("${prefix}_LICENSE.txt missing for a redistributed library", shared("engines/${prefix}_LICENSE.txt").exists())
        }
        val versions = shared("engines/VERSIONS.json").readText()
        listOf("\"klinecharts\": \"10.1.1\"", "\"openalgo-charts\": \"2.7.5\"", "\"echarts\": \"6.1.0\"", "\"uplot\": \"1.6.32\"", "\"@getcandlekit/charts\": \"0.2.1\"")
            .forEach { assertTrue("VERSIONS.json does not pin $it", versions.contains(it)) }
    }

    @Test
    fun `the web app offers exactly the same libraries as the app`() {
        val appJs = web("app.js").readText()
        val block = appJs.substringAfter("const CHART_LIBRARIES = [").substringBefore("];")
        val webIds = Regex("id: \"([a-z-]+)\"").findAll(block).map { it.groupValues[1] }.toSet()
        assertEquals(ChartLibrary.entries.map { it.engineId }.toSet(), webIds)
    }

    @Test
    fun `the page never loads a library from the network`() {
        // It holds a native bridge in the app; every engine must come from the bundled files.
        assertFalse(Regex("""src\s*=\s*["']https?://""").containsMatchIn(chartHtml))
        assertFalse(Regex("""loadScript\(\s*["']https?://""").containsMatchIn(chartHtml))
        assertFalse(adapters.contains("http://") || adapters.contains("https://"))
    }
}
