package com.example.domain.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as tools/zones/calculators.test.cjs, so the app and the web agree. */
class TradingCalculatorsTest {

    private fun <T> ok(r: CalcResult<T>): T = (r as? CalcResult.Ok)?.value ?: throw AssertionError("expected Ok, got $r")
    private val eps = 1e-6

    @Test
    fun `position size keeps the loss within the risk budget`() {
        val r = ok(TradingCalculators.positionSize(500_000.0, 1.0, 1450.0, 1430.0))
        assertEquals(5000.0, r.riskBudget, eps)
        assertEquals(250L, r.quantity)
        assertEquals(362_500.0, r.capitalRequired, eps)
        assertEquals(75L * 3, ok(TradingCalculators.positionSize(500_000.0, 1.0, 1450.0, 1430.0, 75.0)).quantity)
        val capped = ok(TradingCalculators.positionSize(100_000.0, 2.0, 1000.0, 999.0))
        assertEquals(100L, capped.quantity)
        assertEquals(1, capped.notes.size)
        assertTrue(TradingCalculators.positionSize(0.0, 1.0, 10.0, 9.0) is CalcResult.Error)
    }

    @Test
    fun `risk reward and break-even win rate`() {
        val r = ok(TradingCalculators.riskReward(TradeDirection.LONG, 100.0, 95.0, 110.0))
        assertEquals(2.0, r.ratio, eps)
        assertEquals(100.0 / 3, r.breakEvenWinRate, eps)
        assertEquals(listOf(105.0, 110.0, 115.0), r.targets.map { it.price })
        val s = ok(TradingCalculators.riskReward(TradeDirection.SHORT, 100.0, 104.0, 92.0))
        assertEquals(listOf(96.0, 92.0, 88.0), s.targets.map { it.price })
        assertTrue(TradingCalculators.riskReward(TradeDirection.LONG, 100.0, 105.0, 110.0) is CalcResult.Error)
    }

    @Test
    fun `stop loss from zone, percentage and ATR`() {
        assertEquals(194.61, ok(TradingCalculators.stopLossTarget(StopMethod.ZONE, TradeDirection.LONG, 200.0, distal = 195.0, bufferPct = 0.2)).stop, eps)
        val p = ok(TradingCalculators.stopLossTarget(StopMethod.PERCENT, TradeDirection.SHORT, 200.0, pct = 2.0))
        assertEquals(204.0, p.stop, eps)
        assertEquals(192.0, p.targets[1].price, eps)
        val a = ok(TradingCalculators.stopLossTarget(StopMethod.ATR, TradeDirection.LONG, 200.0, atr = 4.0, multiple = 1.5))
        assertEquals(194.0, a.stop, eps)
        assertEquals(218.0, a.targets[2].price, eps)
    }

    @Test
    fun `stock average and averaging down`() {
        val r = ok(TradingCalculators.stockAverage(listOf(Buy(100.0, 10.0), Buy(80.0, 10.0)), 70.0, 85.0))
        assertEquals(90.0, r.average, eps)
        assertEquals(1800.0, r.invested, eps)
        assertTrue(r.averaging!!.possible)
        assertEquals(7L, r.averaging!!.shares)
        assertFalse(ok(TradingCalculators.stockAverage(listOf(Buy(100.0, 1.0)), 110.0, 90.0)).averaging!!.possible)
    }

    @Test
    fun `pivot points`() {
        fun level(r: PivotResult, n: String) = r.levels.first { it.name == n }.price
        val c = ok(TradingCalculators.pivots(110.0, 90.0, 100.0, PivotMethod.CLASSIC))
        assertEquals(100.0, level(c, "P"), eps)
        assertEquals(110.0, level(c, "R1"), eps)
        assertEquals(130.0, level(c, "R3"), eps)
        val cam = ok(TradingCalculators.pivots(110.0, 90.0, 100.0, PivotMethod.CAMARILLA))
        assertEquals(111.0, level(cam, "R4"), eps)
        assertEquals(94.5, level(cam, "S3"), eps)
        assertEquals(102.0, level(ok(TradingCalculators.pivots(110.0, 90.0, 104.0, PivotMethod.WOODIE)), "P"), eps)
        val cpr = ok(TradingCalculators.pivots(110.0, 90.0, 104.0, PivotMethod.CPR))
        assertEquals(100.0, level(cpr, "BC"), eps)
        assertEquals(2 * 304.0 / 3 - 100.0, level(cpr, "TC"), eps)
        assertEquals(107.64, level(ok(TradingCalculators.pivots(110.0, 90.0, 100.0, PivotMethod.FIBONACCI)), "R1"), eps)
    }

    @Test
    fun `fibonacci retracements and extensions`() {
        val up = ok(TradingCalculators.fibonacci(200.0, 100.0, up = true))
        assertEquals(138.2, up.retracements.first { it.ratio == 0.618 }.price, eps)
        assertEquals(261.8, up.extensions.first { it.ratio == 1.618 }.price, eps)
        val down = ok(TradingCalculators.fibonacci(200.0, 100.0, up = false))
        assertEquals(150.0, down.retracements.first { it.ratio == 0.5 }.price, eps)
        assertEquals(72.8, down.extensions.first { it.ratio == 1.272 }.price, eps)
    }

    @Test
    fun `zone score`() {
        assertEquals(7.0, ok(TradingCalculators.zoneScore(ZoneFreshness.FRESH, ZoneLegOut.TWO, 2)).total, eps)
        val r = ok(TradingCalculators.zoneScore(ZoneFreshness.ONCE, ZoneLegOut.ONE, 4, ZoneContext.FULL))
        assertEquals(3.5, r.total, eps)
        assertEquals("C", r.grade)
        assertEquals(1, r.notes.size)
        assertTrue(TradingCalculators.zoneScore(ZoneFreshness.FRESH, ZoneLegOut.TWO, 7) is CalcResult.Error)
    }

    @Test
    fun `alert planner`() {
        val p = ok(TradingCalculators.plan("reliance", TradeDirection.LONG, 1450.0, 1430.0, 1490.0, 5000.0))
        assertEquals("RELIANCE", p.symbol)
        assertEquals(2.0, p.ratio, eps)
        assertEquals(250L, p.quantity)
        assertEquals(10_000.0, p.totalReward!!, eps)
        val text = TradingCalculators.planText(p)
        assertTrue(text.contains("RELIANCE"))
        assertTrue(text.contains("Reward:risk: 1:2.00"))
    }
}
