package com.example.ui.screens.chart

import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.EngineeredLiquidityCluster
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.EngineeredPoolKind
import com.example.domain.chart.EngineeredPoolStatus
import com.example.domain.chart.EngineeredTrendline
import com.example.domain.chart.FibRetracementLevel
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityConsolidationBox
import com.example.domain.chart.LiquiditySweepEvent
import com.example.domain.chart.SpotAlignmentStatus
import com.example.domain.chart.TrendEmaState
import com.example.domain.chart.TrendikaterrBacktestHud
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.chart.TtcChartMarker
import com.example.domain.chart.TtcChartRole
import com.example.domain.chart.TtcMarkerKind
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The overlay translation that lets the main chart move from the native canvas to Lightweight
 * Charts without losing an overlay. The thing being protected is that a level reads the same on
 * either renderer: same colour, same dash, same emphasis, anchored to the same bar.
 */
class LightweightChartOverlaysTest {

    private val base = 1_765_079_100L // 2025-12-07 03:45 UTC, an NSE open
    private val candles = (0 until 30).map { i ->
        Candle(Instant.ofEpochSecond(base + i * 900L), 100.0 + i, 102.0 + i, 99.0 + i, 101.0 + i, 1_000.0)
    }

    private fun time(i: Int) = base + i * 900L

    @Test
    fun `camarilla levels become price lines styled like the native canvas`() {
        val cam = CamarillaLevels(
            pp = 100.0, h1 = 101.0, h2 = 102.0, h3 = 103.0, h4 = 104.0,
            l1 = 99.0, l2 = 98.0, l3 = 97.0, l4 = 96.0,
            priorHigh = 105.0, priorLow = 95.0, priorClose = 100.0, isPriorSession = true
        )
        val lines = LightweightChartOverlays.build(candles, isDark = true, camarilla = cam).priceLines
        assertEquals(9, lines.size)

        val pp = lines.single { it.id == "cam_PP" }
        assertEquals("Cam PP", pp.title)
        assertEquals("the pivot is the one solid, heavier line", LINE_STYLE_SOLID, pp.lineStyle)
        assertEquals(2, pp.lineWidth)
        assertEquals("rgba(148,163,184,0.90)", pp.colorHex)

        val h3 = lines.single { it.id == "cam_H3" }
        assertEquals(LINE_STYLE_DASHED, h3.lineStyle)
        assertEquals("H3 is a strong level: dark-theme bear colour at 0.9", "rgba(239,83,80,0.90)", h3.colorHex)

        val h1 = lines.single { it.id == "cam_H1" }
        assertEquals("H1 is a weak level: amber at 0.55", "rgba(245,158,11,0.55)", h1.colorHex)
    }

    @Test
    fun `fibonacci retracements and pivots keep their golden-zone emphasis`() {
        val fib = FibonacciLevels(
            pivot = 100.0, r1 = 102.0, r2 = 104.0, r3 = 106.0, s1 = 98.0, s2 = 96.0, s3 = 94.0,
            swingHigh = 110.0, swingLow = 90.0, swingHighIndex = 20, swingLowIndex = 5,
            isUptrendSwing = true,
            retracements = listOf(
                FibRetracementLevel(0.236, "23.6%", 105.28),
                FibRetracementLevel(0.618, "61.8%", 97.64)
            ),
            isPriorSession = false
        )
        val lines = LightweightChartOverlays.build(candles, isDark = false, fibonacci = fib).priceLines
        assertEquals("2 retracements + 7 pivots", 9, lines.size)
        assertEquals("rgba(168,85,247,0.50)", lines.single { it.title == "23.6%" }.colorHex)
        assertEquals("rgba(245,158,11,0.78)", lines.single { it.title == "61.8%" }.colorHex)

        val pivot = lines.single { it.title == "Fib P" }
        assertEquals(LINE_STYLE_SOLID, pivot.lineStyle)
        // Light theme bear colour for resistance.
        assertEquals("rgba(224,47,63,0.80)", lines.single { it.title == "Fib R1" }.colorHex)
    }

    @Test
    fun `liquidity boxes, trendlines, pools and sweeps land on the right bars`() {
        val liq = EngineeredLiquidityOverlay(
            clusters = listOf(
                EngineeredLiquidityCluster(EngineeredPoolKind.EQUAL_HIGHS, 125.0, listOf(12, 18), EngineeredPoolStatus.RESTING)
            ),
            trendlines = listOf(
                EngineeredTrendline(isBuySide = true, startIndex = 4, startPrice = 130.0, endIndex = 24, endPrice = 126.0, touchCount = 3)
            ),
            boxes = listOf(LiquidityConsolidationBox(startIndex = 10, endIndex = 16, high = 118.0, low = 110.0)),
            sweeps = listOf(
                LiquiditySweepEvent(
                    index = 22, direction = SignalDirection.LONG, sweptPrice = 120.0, sweepExtreme = 119.5,
                    sourceLabel = "EQL Sweep + MSS", displacementConfirmed = true, mssConfirmed = true
                )
            )
        )
        val payload = LightweightChartOverlays.build(candles, isDark = true, liquidity = liq)

        val box = payload.zoneBoxes.single()
        assertEquals(time(10), box.startTimeSec)
        assertEquals(time(16), box.endTimeSec)
        assertEquals(118.0, box.high, 0.0)

        val tl = payload.lineOverlays.single { it.id == "liqtl_0" }
        assertEquals(LINE_STYLE_DASHED, tl.lineStyle)
        assertEquals("buy-side trendline uses the bear colour", "#EF5350", tl.colorHex)
        assertEquals(listOf(time(4), time(24)), tl.points.map { it.timeSec })
        assertEquals(130.0, tl.points.first().value!!, 1e-9)
        assertEquals(126.0, tl.points.last().value!!, 1e-9)

        // A stop pool runs from its first touch to the last bar, like the native right-edge line.
        val pool = payload.lineOverlays.single { it.id == "liqcl_0" }
        assertEquals(listOf(time(12), time(29)), pool.points.map { it.timeSec })

        val sweep = payload.markers.single()
        assertEquals(time(22), sweep.timeSec)
        assertEquals(119.5, sweep.price!!, 0.0)
        assertEquals("atPriceMiddle", sweep.position)
        assertEquals("#26A69A", sweep.colorHex)
    }

    @Test
    fun `out-of-range indices are clamped or dropped, never guessed`() {
        val liq = EngineeredLiquidityOverlay(
            boxes = listOf(LiquidityConsolidationBox(startIndex = 25, endIndex = 400, high = 2.0, low = 1.0)),
            sweeps = listOf(
                LiquiditySweepEvent(400, SignalDirection.SHORT, 1.0, 1.0, "TL Sweep", false, false)
            )
        )
        val payload = LightweightChartOverlays.build(candles, isDark = true, liquidity = liq)
        assertEquals("a box running past the data ends on the last bar", time(29), payload.zoneBoxes.single().endTimeSec)
        assertTrue("a sweep on a bar that does not exist is dropped", payload.markers.isEmpty())
        assertTrue(LightweightChartOverlays.build(emptyList(), isDark = true, liquidity = liq).zoneBoxes.isEmpty())
    }

    @Test
    fun `trendikaterr EMA is coloured by state and stop lines break between trades`() {
        val n = candles.size
        val ema = List(n) { i -> if (i < 2) null else 100.0 + i }
        val states = List(n) { i ->
            when {
                i < 2 -> null
                i < 12 -> TrendEmaState.BEARISH_RED
                i < 20 -> TrendEmaState.RECOVERY_GREEN
                else -> TrendEmaState.BULLISH_BLUE
            }
        }
        // Two trades, with no stop between them.
        val sl = List(n) { i -> if (i in 5..8 || i in 15..18) 95.0 else null }
        val ttc = TrendikaterrTtcResult(
            ema11 = ema,
            emaStates = states,
            breakoutLevelSeries = List(n) { null },
            activeSlSeries = sl,
            activeTpSeries = List(n) { null },
            markers = listOf(
                TtcChartMarker(index = 5, price = 105.0, kind = TtcMarkerKind.BUY),
                TtcChartMarker(index = 8, price = 108.0, kind = TtcMarkerKind.EXIT_TP, pnlPoints = 3.0)
            ),
            trades = emptyList(),
            hud = hud()
        )
        val payload = LightweightChartOverlays.build(candles, isDark = true, trendikaterr = ttc)

        val emaLine = payload.lineOverlays.single { it.id == "ttc_ema11" }
        assertEquals("leading nulls trimmed", time(2), emaLine.points.first().timeSec)
        assertEquals(TrendEmaState.BEARISH_RED.colorHex, emaLine.points.first { it.timeSec == time(5) }.colorHex)
        assertEquals(TrendEmaState.BULLISH_BLUE.colorHex, emaLine.points.last().colorHex)

        val stop = payload.lineOverlays.single { it.id == "ttc_sl" }
        assertEquals(time(5), stop.points.first().timeSec)
        assertEquals(time(18), stop.points.last().timeSec)
        // The bars between the trades are gaps, not a line from bar 8 straight to bar 15.
        assertNull(stop.points.first { it.timeSec == time(11) }.value)

        assertTrue("an all-null series produces no overlay", payload.lineOverlays.none { it.id == "ttc_breakout" })

        assertEquals(listOf("BUY", "TP"), payload.markers.map { it.text })
        assertEquals("#00E676", payload.markers.last().colorHex)
    }

    @Test
    fun `trade lines keep their dash and a sane width`() {
        val lines = LightweightChartOverlays.build(
            candles,
            isDark = true,
            tradeLines = listOf(
                GoChartTradeLine(price = 112.0, label = "Entry", colorHex = "#38BDF8", dashed = false, lineWidth = 1.6),
                GoChartTradeLine(price = 108.0, label = "SL", colorHex = "#EF5350", dashed = true, lineWidth = 12.0)
            )
        ).priceLines
        assertEquals(LINE_STYLE_SOLID, lines[0].lineStyle)
        assertEquals(2, lines[0].lineWidth)
        assertEquals(LINE_STYLE_DASHED, lines[1].lineStyle)
        assertEquals("the library accepts widths 1-4", 4, lines[1].lineWidth)
    }

    @Test
    fun `rgba conversion handles alpha and leaves non-hex colours alone`() {
        assertEquals("rgba(38,166,154,0.50)", LightweightChartOverlays.rgba("#26A69A", 0.5))
        assertEquals("rgba(0,0,0,1.00)", LightweightChartOverlays.rgba("#000000", 2.0))
        assertEquals("rgba(1,2,3,0.4)", LightweightChartOverlays.rgba("rgba(1,2,3,0.4)", 0.9))
    }

    private fun hud() = TrendikaterrBacktestHud(
        chartRole = TtcChartRole.SPOT_EQUITY,
        resolvedSpotSymbol = null,
        spotStatus = SpotAlignmentStatus.NOT_APPLICABLE,
        currentEmaState = null,
        currentEma11 = null,
        currentAdx = null,
        currentVwap = null,
        volSpikeActive = false,
        activeBreakoutLevel = null,
        suggestedLots = 0,
        suggestedQty = 0,
        lotSize = 1,
        totalTrades = 0,
        wins = 0,
        losses = 0,
        winRatePercent = 0.0,
        netPoints = 0.0,
        netPnlInr = 0.0,
        maxDrawdownInr = 0.0,
        activeDirection = null,
        activeEntry = null,
        activeSl = null,
        activeTp = null,
        trailActive = false
    )
}
