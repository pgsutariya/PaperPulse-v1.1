package com.example

import com.example.domain.hub.ToolAvailability
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.hub.ToolNavCategory
import com.example.domain.hub.ToolTradingStyle
import com.example.domain.ratio.PairTradingEngine
import com.example.domain.ratio.PairTradingSignal
import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Random
import kotlin.math.exp
import kotlin.math.roundToLong

class EngleGrangerAndToolHubTest {

    private fun makeCandle(ts: Long, close: Double): Candle = Candle(
        timestamp = Instant.ofEpochSecond(ts),
        open = close,
        high = close * 1.002,
        low = close * 0.998,
        close = close,
        volume = 1000.0
    )

    @Test
    fun cointegratedPairPassesAdfEcmAndAdl() {
        val rng = Random(42L)
        val n = 160
        var logX = 4.6
        var u = 0.0
        val candlesA = ArrayList<Candle>(n)
        val candlesB = ArrayList<Candle>(n)
        val trueSlope = 1.2
        val trueIntercept = 0.5

        for (i in 0 until n) {
            // I(1) random walk driver for X
            logX += rng.nextGaussian() * 0.02
            // Stationary AR(1) equilibrium error (rho = 0.45)
            u = 0.45 * u + rng.nextGaussian() * 0.012
            val logY = trueIntercept + trueSlope * logX + u
            val ts = 1_700_000_000L + i * 3600L
            candlesB.add(makeCandle(ts, exp(logX)))
            candlesA.add(makeCandle(ts, exp(logY)))
        }

        val res = PairTradingEngine.analyzePair(
            symbolA = "HDFCBANK",
            candlesA = candlesA,
            symbolB = "ICICIBANK",
            candlesB = candlesB
        )
        val eg = res.engleGranger
        assertNotNull("Expected Engle-Granger result for n=$n", eg)
        eg!!

        assertTrue(
            "MacKinnon (1991) ordering violated: ${eg.critical1Pct}, ${eg.critical5Pct}, ${eg.critical10Pct}",
            eg.critical1Pct < eg.critical5Pct && eg.critical5Pct < eg.critical10Pct && eg.critical10Pct < 0.0
        )
        assertTrue(
            "Expected stationary residuals at 5%: adf=${eg.adfTStat}, crit5=${eg.critical5Pct}",
            eg.isStationary5Pct
        )
        assertTrue(
            "Expected negative ECM adjustment alpha, got ${eg.ecmAlpha}",
            eg.ecmAlphaNegative && eg.ecmAlpha < 0.0
        )
        assertTrue("Expected isCointegrated == true", res.isCointegrated)
        assertFalse("Genuine cointegrated pair must not be flagged spurious", eg.isSpuriousRisk)
        assertEquals("Static OLS hedge ratio should approximate 1.2", trueSlope, eg.hedgeRatio, 0.15)
        assertNotNull("Expected ADL(1,1) long-run ratio", eg.adlLongRunHedgeRatio)
        assertTrue("ADL(1,1) ratio must be finite", eg.adlLongRunHedgeRatio!!.isFinite())
    }

    @Test
    fun spuriousTrendingRandomWalksAreBlocked() {
        val rng = Random(123L)
        val n = 160
        var logX = 4.5
        var logY = 5.0
        val candlesA = ArrayList<Candle>(n)
        val candlesB = ArrayList<Candle>(n)

        for (i in 0 until n) {
            // Independent upward drifts create high raw correlation with NO equilibrium
            logX += 0.008 + rng.nextGaussian() * 0.015
            logY += 0.006 + rng.nextGaussian() * 0.015
            val ts = 1_700_000_000L + i * 3600L
            candlesB.add(makeCandle(ts, exp(logX)))
            candlesA.add(makeCandle(ts, exp(logY)))
        }

        val res = PairTradingEngine.analyzePair(
            symbolA = "SYM_A",
            candlesA = candlesA,
            symbolB = "SYM_B",
            candlesB = candlesB
        )
        val eg = res.engleGranger
        assertNotNull(eg)
        eg!!

        assertTrue("Expected strong raw correlation (|r|>=0.60), got ${res.correlation}", kotlin.math.abs(res.correlation) >= 0.60)
        assertFalse("Independent drifted random walks must not pass cointegration", res.isCointegrated)
        assertTrue("Expected spurious regression flag", eg.isSpuriousRisk)
        assertEquals("Spurious pairs must be forced to NEUTRAL signal", PairTradingSignal.NEUTRAL, res.signal)
    }

    @Test
    fun toolHubRegistryCoversAllCategoriesStylesAndLiveDestinations() {
        // Every one of the 7 categories must have at least one item
        ToolNavCategory.entries.forEach { cat ->
            val count = ToolHubRegistry.filter(cat, ToolTradingStyle.ALL).size
            assertTrue("Category ${cat.name} should not be empty", count > 0)
        }

        // Every LIVE tool must map to a non-null destination; NEXT tools have roadmap notes
        ToolHubRegistry.items.forEach { item ->
            if (item.availability == ToolAvailability.LIVE) {
                assertNotNull("LIVE item ${item.id} must have a destination", item.destination)
            } else {
                assertNotNull("NEXT item ${item.id} should explain its roadmap phase", item.roadmapNote)
            }
        }

        // Filtering by Option selling / Expiry day should return relevant live tools
        val expiryOptions = ToolHubRegistry.filter(ToolNavCategory.OPTIONS, ToolTradingStyle.EXPIRY_DAY)
        assertTrue("Expected expiry-day option tools", expiryOptions.isNotEmpty())
        assertTrue(expiryOptions.all { ToolTradingStyle.EXPIRY_DAY in it.styles })

        // Cross-category search works
        val gexHits = ToolHubRegistry.filter(ToolNavCategory.MARKETS, ToolTradingStyle.ALL, query = "gex")
        assertTrue("Cross-category search should find GEX", gexHits.any { it.id == "opt_gex" })
        val (live, total) = ToolHubRegistry.totalLiveCount()
        assertTrue("Expected substantial live coverage ($live/$total)", live in 25..total)
        // Ensure zero duplicate IDs
        assertEquals(total, ToolHubRegistry.items.map { it.id }.toSet().size)
        assertTrue(total.toDouble().roundToLong() == total.toLong())
    }
}
