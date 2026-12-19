package com.example.domain.chart

import com.example.data.repository.ChartIndicatorPresetStore
import com.example.domain.analysis.MarketAnalyzer
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.screens.chart.ChartOverlays
import com.example.ui.screens.chart.LowerPane
import com.example.ui.screens.chart.TradingViewChartPayloadBuilder
import com.example.ui.screens.chart.TvChartStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ChartIndicatorPresetTest {

    @Test
    fun `default preset contains exactly AI Patterns, AI Renko ST, Volume, and SMA 20`() {
        val defaultPreset = ChartIndicatorPreset.DEFAULT
        val expected = setOf(
            ChartIndicator.AI_PATTERNS,
            ChartIndicator.AI_RENKO_ST,
            ChartIndicator.VOLUME,
            ChartIndicator.SMA_20
        )

        assertEquals(expected, defaultPreset.enabled)
        assertEquals(4, defaultPreset.enabled.size)
        assertEquals(expected, ChartIndicatorPreset().enabled)
    }

    @Test
    fun `all non-default indicators default OFF`() {
        val defaultPreset = ChartIndicatorPreset.DEFAULT
        val expectedOff = listOf(
            ChartIndicator.EMA_9,
            ChartIndicator.EMA_20,
            ChartIndicator.EMA_21,
            ChartIndicator.EMA_50,
            ChartIndicator.RSI,
            ChartIndicator.MACD,
            ChartIndicator.BOLLINGER,
            ChartIndicator.VWAP,
            ChartIndicator.ATR,
            ChartIndicator.STOCHASTIC,
            ChartIndicator.CAMARILLA_LEVELS,
            ChartIndicator.FIBONACCI_LEVELS,
            ChartIndicator.ENGINEERED_LIQUIDITY,
            ChartIndicator.TRENDIKATERR_TTC,
            ChartIndicator.LIQUIDITY_DELTA_PROFILER,
            ChartIndicator.PIVOTS,
            ChartIndicator.OTE_FIB,
            ChartIndicator.RANGE_2_6
        )

        expectedOff.forEach { indicator ->
            assertFalse("$indicator must default OFF", defaultPreset.isEnabled(indicator))
        }
        assertEquals(ChartIndicator.entries.size, defaultPreset.enabled.size + expectedOff.size)
    }

    @Test
    fun `default ChartOverlays enables only the four preset indicators`() {
        val overlays = ChartOverlays()
        val fromPreset = ChartOverlays.fromPreset(ChartIndicatorPreset.DEFAULT)

        assertEquals(overlays, fromPreset)
        assertTrue(overlays.chartPatterns)
        assertTrue(overlays.renkoSupertrend)
        assertTrue(overlays.volume)
        assertTrue(overlays.sma20)

        assertFalse(overlays.ema9)
        assertFalse(overlays.ema20)
        assertFalse(overlays.ema21)
        assertFalse(overlays.ema50)
        assertFalse(overlays.ema921)
        assertFalse(overlays.ema50200)
        assertFalse(overlays.bollinger)
        assertFalse(overlays.vwap)
        assertFalse(overlays.vwapBands)
        assertFalse(overlays.rsi)
        assertFalse(overlays.macd)
        assertFalse(overlays.atr)
        assertFalse(overlays.stochastic)
        assertFalse(overlays.htfShadow)
        assertFalse(overlays.pivots)
        assertFalse(overlays.smcZones)
        assertFalse(overlays.liquidity)
        assertFalse(overlays.structure)
        assertFalse(overlays.premiumDiscount)
        assertFalse(overlays.volumeProfile)
        assertFalse(overlays.divergences)
        assertFalse(overlays.setupLevels)
        assertFalse(overlays.redBar)
        assertFalse(overlays.firstRedRange)
        assertFalse(overlays.camarillaLevels)
        assertFalse(overlays.fibonacciLevels)
        assertFalse(overlays.engineeredLiquidity)
        assertFalse(overlays.trendikaterrTtc)
        assertFalse(overlays.liquidityDeltaProfiler)
        assertFalse(overlays.range26)
    }

    @Test
    fun `preset toggle and json serialization round-trip cleanly`() {
        val json = Json { ignoreUnknownKeys = true }
        val custom = ChartIndicatorPreset.DEFAULT
            .toggle(ChartIndicator.EMA_9)
            .toggle(ChartIndicator.RSI)
            .toggle(ChartIndicator.SMA_20)

        assertTrue(custom.isEnabled(ChartIndicator.EMA_9))
        assertTrue(custom.isEnabled(ChartIndicator.RSI))
        assertFalse(custom.isEnabled(ChartIndicator.SMA_20))
        // Original default must remain untouched
        assertTrue(ChartIndicatorPreset.DEFAULT.isEnabled(ChartIndicator.SMA_20))

        val encoded = json.encodeToString(ChartIndicatorPreset.serializer(), custom)
        val decoded = json.decodeFromString(ChartIndicatorPreset.serializer(), encoded)
        assertEquals(custom, decoded)
    }

    @Test
    fun `live toggles do not overwrite saved preset until saved explicitly`() = runTest {
        val store = FakeChartIndicatorPresetStore()
        val initialSaved = store.chartIndicatorPresetFlow.first()
        assertEquals(ChartIndicatorPreset.DEFAULT, initialSaved)

        // Simulate live-only toggle
        val liveSelection = initialSaved.toggle(ChartIndicator.VWAP).toggle(ChartIndicator.MACD)
        // Store still holds the untouched 4-indicator default
        assertEquals(ChartIndicatorPreset.DEFAULT, store.chartIndicatorPresetFlow.first())

        // Explicit "Save as default" persists the custom preset
        store.updateChartIndicatorPreset(liveSelection)
        assertEquals(liveSelection, store.chartIndicatorPresetFlow.first())

        // Reset restores the exact 4 defaults
        store.resetChartIndicatorPreset()
        assertEquals(ChartIndicatorPreset.DEFAULT, store.chartIndicatorPresetFlow.first())
    }

    @Test
    fun `default preset payload includes SMA 20 and Volume and omits EMA, VWAP, and Bollinger`() {
        val baseTime = Instant.parse("2025-02-01T09:15:00Z")
        val candles = (0 until 60).map { i ->
            val close = 100.0 + i * 0.5
            Candle(
                timestamp = baseTime.plusSeconds(i * 300L),
                open = close - 0.3,
                high = close + 0.6,
                low = close - 0.7,
                close = close,
                volume = 1_000.0 + i * 25.0
            )
        }
        val analysis = MarketAnalyzer.analyze(
            candles = candles,
            timeframe = Timeframe.M5,
            segment = MarketSegment.NSE,
            higherTimeframe = null
        )

        // Verify SMA-20 value at index 19 equals arithmetic mean of first 20 closes
        val expectedSma19 = candles.take(20).map { it.close }.average()
        assertNotNull(analysis.sma20[19])
        assertEquals(expectedSma19, analysis.sma20[19]!!, 1e-6)

        val payload = TradingViewChartPayloadBuilder.build(
            symbol = "RELIANCE",
            analysis = analysis,
            overlays = ChartOverlays.fromPreset(ChartIndicatorPreset.DEFAULT),
            lowerPane = LowerPane.VOLUME,
            focusSetup = null,
            chartStyle = TvChartStyle.CANDLES,
            logScale = false,
            magnetCrosshair = true
        )

        val lineIds = payload.overlayLines.map { it.id }.toSet()
        assertTrue("SMA 20 must be included in default preset", "sma20" in lineIds)
        assertFalse("EMA 9 must be off by default", "ema9" in lineIds)
        assertFalse("EMA 20 must be off by default", "ema20" in lineIds)
        assertFalse("EMA 21 must be off by default", "ema21" in lineIds)
        assertFalse("EMA 50 must be off by default", "ema50" in lineIds)
        assertFalse("VWAP must be off by default", "vwap" in lineIds)
        assertFalse("Bollinger must be off by default", "bb_upper" in lineIds)
        assertTrue("Volume histogram must be populated by default", payload.lowerPane.histogram.isNotEmpty())
    }

    @Test
    fun `growthvista analytical preset enables VWAP, EMA 9, EMA 20, MACD, RSI, and Volume`() {
        val analyticalPreset = ChartIndicatorPreset(ChartIndicatorPreset.GROWTHVISTA_ANALYTICAL_ENABLED)
        val overlays = ChartOverlays.fromPreset(analyticalPreset)

        assertTrue(overlays.vwap)
        assertTrue(overlays.ema9)
        assertTrue(overlays.ema20)
        assertTrue(overlays.macd)
        assertTrue(overlays.rsi)
        assertTrue(overlays.volume)

        val baseTime = Instant.parse("2025-02-01T09:15:00Z")
        val candles = (0 until 60).map { i ->
            val close = 200.0 + i * 0.75
            Candle(
                timestamp = baseTime.plusSeconds(i * 300L),
                open = close - 0.4,
                high = close + 0.8,
                low = close - 0.6,
                close = close,
                volume = 2_000.0 + i * 40.0
            )
        }
        val analysis = MarketAnalyzer.analyze(
            candles = candles,
            timeframe = Timeframe.M5,
            segment = MarketSegment.NSE,
            higherTimeframe = null
        )
        val payload = TradingViewChartPayloadBuilder.build(
            symbol = "NIFTY",
            analysis = analysis,
            overlays = overlays,
            lowerPane = LowerPane.MACD,
            focusSetup = null,
            chartStyle = TvChartStyle.CANDLES,
            logScale = false,
            magnetCrosshair = true
        )

        val lineIds = payload.overlayLines.map { it.id }.toSet()
        assertTrue("VWAP must be present in Growthvista analytical preset", "vwap" in lineIds)
        assertTrue("EMA 9 must be present in Growthvista analytical preset", "ema9" in lineIds)
        assertTrue("EMA 20 must be present in Growthvista analytical preset", "ema20" in lineIds)
        assertTrue("MACD lower pane lines must be populated", payload.lowerPane.lines.isNotEmpty())
    }

    private class FakeChartIndicatorPresetStore : ChartIndicatorPresetStore {
        private val state = MutableStateFlow(ChartIndicatorPreset.DEFAULT)
        override val chartIndicatorPresetFlow: Flow<ChartIndicatorPreset> = state
        override suspend fun updateChartIndicatorPreset(preset: ChartIndicatorPreset) {
            state.value = preset
        }
        override suspend fun resetChartIndicatorPreset() {
            state.value = ChartIndicatorPreset.DEFAULT
        }
    }
}
