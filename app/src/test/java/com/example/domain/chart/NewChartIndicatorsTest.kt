package com.example.domain.chart

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZonedDateTime

class NewChartIndicatorsTest {

    @Test
    fun `camarilla levels match exact H1-H4 and L1-L4 formulas from prior session`() {
        // Prior day H=120, L=100, C=110 => R=20, PP=110
        val day1Start = ZonedDateTime.parse("2026-04-01T09:15:00+05:30").toInstant()
        val day2Start = ZonedDateTime.parse("2026-04-02T09:15:00+05:30").toInstant()
        val candles = listOf(
            Candle(day1Start, 105.0, 120.0, 100.0, 108.0, 1_000.0),
            Candle(day1Start.plusSeconds(300), 108.0, 115.0, 104.0, 110.0, 1_200.0),
            Candle(day2Start, 111.0, 114.0, 109.0, 112.0, 1_100.0),
            Candle(day2Start.plusSeconds(300), 112.0, 116.0, 111.0, 115.0, 1_300.0)
        )

        val cam = PivotLevelsCalculator.computeCamarilla(candles, MarketSegment.NSE)
        assertNotNull(cam)
        cam!!
        assertTrue(cam.isPriorSession)
        assertEquals(110.0, cam.pp, 1e-6)
        assertEquals(110.0 + 20.0 * 1.1 / 12.0, cam.h1, 1e-6)
        assertEquals(110.0 + 20.0 * 1.1 / 6.0, cam.h2, 1e-6)
        assertEquals(110.0 + 20.0 * 1.1 / 4.0, cam.h3, 1e-6)
        assertEquals(110.0 + 20.0 * 1.1 / 2.0, cam.h4, 1e-6)
        assertEquals(110.0 - 20.0 * 1.1 / 12.0, cam.l1, 1e-6)
        assertEquals(110.0 - 20.0 * 1.1 / 6.0, cam.l2, 1e-6)
        assertEquals(110.0 - 20.0 * 1.1 / 4.0, cam.l3, 1e-6)
        assertEquals(110.0 - 20.0 * 1.1 / 2.0, cam.l4, 1e-6)
    }

    @Test
    fun `fibonacci levels compute exact daily pivots and swing retracements`() {
        val day1Start = ZonedDateTime.parse("2026-04-01T09:15:00+05:30").toInstant()
        val day2Start = ZonedDateTime.parse("2026-04-02T09:15:00+05:30").toInstant()
        val candles = listOf(
            Candle(day1Start, 105.0, 120.0, 100.0, 108.0, 1_000.0),
            Candle(day1Start.plusSeconds(300), 108.0, 115.0, 104.0, 110.0, 1_200.0),
            Candle(day2Start, 105.0, 110.0, 100.0, 108.0, 1_100.0),
            Candle(day2Start.plusSeconds(300), 108.0, 200.0, 108.0, 195.0, 1_300.0)
        )

        val fib = PivotLevelsCalculator.computeFibonacci(candles, MarketSegment.NSE)
        assertNotNull(fib)
        fib!!
        assertEquals(110.0, fib.pivot, 1e-6)
        assertEquals(110.0 + 0.382 * 20.0, fib.r1, 1e-6)
        assertEquals(110.0 + 0.618 * 20.0, fib.r2, 1e-6)
        assertEquals(110.0 + 1.000 * 20.0, fib.r3, 1e-6)
        assertEquals(110.0 - 0.382 * 20.0, fib.s1, 1e-6)
        assertEquals(110.0 - 0.618 * 20.0, fib.s2, 1e-6)
        assertEquals(110.0 - 1.000 * 20.0, fib.s3, 1e-6)

        // Uptrend swing from low=100 to high=200 => 50% retracement = 150, 61.8% = 138.2
        val ret50 = fib.retracements.first { it.ratio == 0.500 }
        val ret618 = fib.retracements.first { it.ratio == 0.618 }
        assertEquals(150.0, ret50.price, 1e-6)
        assertEquals(138.2, ret618.price, 1e-6)
    }

    @Test
    fun `engineered liquidity detects equal lows sweep with bullish displacement`() {
        val base = Instant.parse("2026-04-02T04:00:00Z")
        // Build clean swing lows around 100.0 at indices 4 and 11, then sweep to 98.2 and displace up
        val prices = listOf(
            106.0 to 105.0, 104.5 to 103.5, 103.0 to 102.0, 101.5 to 100.8,
            100.5 to 101.4, // idx 4: swing low ~ 100.0
            101.5 to 103.0, 103.2 to 104.8, 104.5 to 103.2, 103.0 to 102.0, 102.0 to 101.2,
            101.0 to 100.6,
            100.4 to 101.5, // idx 11: equal swing low ~ 100.05
            101.8 to 103.5, 103.4 to 104.2, 104.0 to 102.5, 102.4 to 101.0,
            100.8 to 101.8, // idx 16: sweep wick below 100.0 and close back above
            101.8 to 106.2, // idx 17: strong bullish displacement + MSS
            106.2 to 108.0,
            108.0 to 109.2
        )
        val candles = prices.mapIndexed { idx, (o, c) ->
            val lo = when (idx) {
                4 -> 100.00
                11 -> 100.05
                16 -> 98.20
                else -> minOf(o, c) - 0.35
            }
            val hi = maxOf(o, c) + 0.4
            Candle(base.plusSeconds(idx * 300L), o, hi, lo, c, 2_000.0)
        }

        val overlay = EngineeredLiquidityAnalyzer.analyze(candles)
        assertTrue("Should detect EQL cluster", overlay.clusters.any { it.kind == EngineeredPoolKind.EQUAL_LOWS })
        assertTrue("Should detect bullish sweep event", overlay.sweeps.any { it.direction == SignalDirection.LONG })
        assertEquals(SignalDirection.LONG, overlay.latestBias)
    }

    @Test
    fun `trendikaterr classifies 3-color 11 EMA states accurately`() {
        assertEquals(TrendEmaState.BULLISH_BLUE, TrendikaterrTtcEngine.classifyEmaState(close = 105.0, ema = 102.0, prevEma = 101.0))
        assertEquals(TrendEmaState.RECOVERY_GREEN, TrendikaterrTtcEngine.classifyEmaState(close = 103.0, ema = 102.0, prevEma = 102.5))
        assertEquals(TrendEmaState.RECOVERY_GREEN, TrendikaterrTtcEngine.classifyEmaState(close = 101.0, ema = 102.0, prevEma = 101.0))
        assertEquals(TrendEmaState.BEARISH_RED, TrendikaterrTtcEngine.classifyEmaState(close = 99.0, ema = 102.0, prevEma = 103.0))
    }

    @Test
    fun `trendikaterr option mode detects CE role, enforces spot alignment, trailing SL and lot sizing`() {
        assertEquals(TtcChartRole.CE_BULLISH, TrendikaterrTtcEngine.detectChartRole("NIFTY26APR24500CE", InstrumentType.OPTIONS))
        assertEquals(TtcChartRole.PE_BEARISH, TrendikaterrTtcEngine.detectChartRole("BANKNIFTY26APR51000PE", InstrumentType.OPTIONS))
        assertEquals(TtcChartRole.SPOT_EQUITY, TrendikaterrTtcEngine.detectChartRole("RELIANCE", InstrumentType.STOCK))
        assertEquals("NIFTY", TrendikaterrTtcEngine.resolveSpotSymbol("NIFTY26APR24500CE"))
        assertEquals("BANKNIFTY", TrendikaterrTtcEngine.resolveSpotSymbol("BANKNIFTY26APR51000PE"))

        // Risk-based lot sizing: 2% of 100,000 = 2,000; SL=10 pts * lotSize 75 = 750/lot => floor(2000/750) = 2 lots
        assertEquals(2, TrendikaterrTtcEngine.computeLots(equity = 100_000.0, riskPct = 2.0, slPoints = 10.0, lotSize = 75))

        // Build option premium candles starting 09:15 IST with 20+ warm-up bars, breakout with volume spike, and 1:2 rally
        val start = ZonedDateTime.parse("2026-04-02T09:15:00+05:30").toInstant()
        val optCandles = mutableListOf<Candle>()
        val spotBullCandles = mutableListOf<Candle>()
        val spotBearCandles = mutableListOf<Candle>()
        for (i in 0 until 50) {
            val ts = start.plusSeconds(i * 300L)
            val optClose = when {
                i < 22 -> 112.0 + (i % 4) * 1.2
                i == 22 -> 124.0 // Breakout above ORB & 10-bar high after 20-bar vol MA warm-up
                else -> 124.0 + (i - 22) * 2.5
            }
            val optVol = if (i == 22) 9_000.0 else 2_000.0
            optCandles += Candle(
                timestamp = ts,
                open = optClose - 1.0,
                high = optClose + 1.5,
                low = optClose - 2.0,
                close = optClose,
                volume = optVol
            )
            // Aligned bullish spot vs blocked bearish spot
            val sBull = 24_000.0 + i * 12.0
            spotBullCandles += Candle(ts, sBull - 5.0, sBull + 8.0, sBull - 8.0, sBull, 50_000.0)
            val sBear = 24_500.0 - i * 12.0
            spotBearCandles += Candle(ts, sBear + 5.0, sBear + 8.0, sBear - 8.0, sBear, 50_000.0)
        }

        val aligned = TrendikaterrTtcEngine.evaluate(
            symbol = "NIFTY26APR24500CE",
            candles = optCandles,
            segment = MarketSegment.NSE,
            instrumentType = InstrumentType.OPTIONS,
            instrumentLotSize = 75,
            spotCandles = spotBullCandles,
            config = TrendikaterrConfig(adxThresholdOption = 0.0)
        )
        assertEquals(TtcChartRole.CE_BULLISH, aligned.hud.chartRole)
        assertEquals(SpotAlignmentStatus.ALIGNED, aligned.hud.spotStatus)
        assertEquals(TrendEmaState.BULLISH_BLUE, aligned.hud.currentEmaState)
        assertTrue("Aligned CE breakout should produce at least one BUY marker", aligned.markers.any { it.kind == TtcMarkerKind.BUY })
        assertTrue("Winning rally should produce positive net points", aligned.hud.netPoints > 0.0)

        val blocked = TrendikaterrTtcEngine.evaluate(
            symbol = "NIFTY26APR24500CE",
            candles = optCandles,
            segment = MarketSegment.NSE,
            instrumentType = InstrumentType.OPTIONS,
            instrumentLotSize = 75,
            spotCandles = spotBearCandles,
            config = TrendikaterrConfig(adxThresholdOption = 0.0)
        )
        assertEquals(SpotAlignmentStatus.BLOCKED, blocked.hud.spotStatus)
        assertFalse("Opposing bearish spot must block CE BUY entries", blocked.markers.any { it.kind == TtcMarkerKind.BUY })
    }
}
