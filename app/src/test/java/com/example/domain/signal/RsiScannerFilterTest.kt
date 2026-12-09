package com.example.domain.signal

import com.example.domain.alerts.AlertAction
import com.example.domain.alerts.AlertCondition
import com.example.domain.alerts.AlertRule
import com.example.domain.alerts.AlertScannerEngine
import com.example.domain.alerts.ScanScope
import com.example.domain.alerts.ScannerFeedGateStatus
import com.example.domain.depth.DepthCapability
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class RsiScannerFilterTest {

    private fun buildCandles(closes: List<Double>): List<Candle> {
        val base = Instant.parse("2026-05-04T04:00:00Z")
        return closes.mapIndexed { idx, close ->
            Candle(
                timestamp = base.plusSeconds(idx * 300L),
                open = close - 0.5,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 1_000.0
            )
        }
    }

    @Test
    fun overboughtSeries_isFilteredWhenEnabled_andAllowedWhenDisabled() {
        val risingCloses = (0 until 25).map { 100.0 + it * 2.0 }

        val enabledEval = RsiScannerFilter.evaluate(
            closes = risingCloses,
            config = RsiScannerFilterConfig(enabled = true)
        )
        assertEquals(RsiZone.OVERBOUGHT, enabledEval.zone)
        assertTrue(enabledEval.isExtreme)
        assertFalse("Overbought series must be filtered out when RSI filter is enabled", enabledEval.passes)
        assertNotNull(enabledEval.rsiValue)
        assertTrue(enabledEval.rsiValue!! >= 70.0)
        assertTrue(enabledEval.badgeLabel.orEmpty().endsWith("OB"))

        val disabledEval = RsiScannerFilter.evaluate(
            closes = risingCloses,
            config = RsiScannerFilterConfig(enabled = false)
        )
        assertEquals(RsiZone.OVERBOUGHT, disabledEval.zone)
        assertTrue("Overbought series must pass when RSI filter is disabled", disabledEval.passes)
    }

    @Test
    fun oversoldSeries_isFilteredWhenEnabled_andAllowedWhenDisabled() {
        val fallingCloses = (0 until 25).map { 200.0 - it * 2.0 }

        val enabledEval = RsiScannerFilter.evaluate(
            closes = fallingCloses,
            config = RsiScannerFilterConfig(enabled = true)
        )
        assertEquals(RsiZone.OVERSOLD, enabledEval.zone)
        assertTrue(enabledEval.isExtreme)
        assertFalse("Oversold series must be filtered out when RSI filter is enabled", enabledEval.passes)
        assertNotNull(enabledEval.rsiValue)
        assertTrue(enabledEval.rsiValue!! <= 30.0)
        assertTrue(enabledEval.badgeLabel.orEmpty().endsWith("OS"))

        val disabledEval = RsiScannerFilter.evaluate(
            closes = fallingCloses,
            config = RsiScannerFilterConfig(enabled = false)
        )
        assertEquals(RsiZone.OVERSOLD, disabledEval.zone)
        assertTrue("Oversold series must pass when RSI filter is disabled", disabledEval.passes)
    }

    @Test
    fun neutralOscillatingSeries_passesWhenEnabled() {
        val neutralCloses = (0 until 30).map { idx ->
            100.0 + if (idx % 2 == 0) 1.2 else -1.2
        }

        val eval = RsiScannerFilter.evaluate(
            closes = neutralCloses,
            config = RsiScannerFilterConfig(enabled = true)
        )
        assertEquals(RsiZone.NEUTRAL, eval.zone)
        assertFalse(eval.isExtreme)
        assertTrue("Healthy mid-band RSI must pass when filter is enabled", eval.passes)
        assertNotNull(eval.rsiValue)
        assertTrue(eval.rsiValue!! in 30.0..70.0)
        assertTrue(eval.badgeLabel.orEmpty().startsWith("RSI "))
    }

    @Test
    fun insufficientCandles_degradesGracefullyWithoutBlocking() {
        val shortCloses = listOf(100.0, 102.0, 104.0, 106.0)
        val eval = RsiScannerFilter.evaluate(
            closes = shortCloses,
            config = RsiScannerFilterConfig(enabled = true, period = 14)
        )
        assertEquals(RsiZone.UNAVAILABLE, eval.zone)
        assertNull(eval.rsiValue)
        assertTrue("Insufficient history must not block signals", eval.passes)
    }

    @Test
    fun customBandsAndSanitization_enforceValidRange() {
        val dirty = RsiScannerFilterConfig(
            enabled = true,
            period = 1,
            oversoldThreshold = 60.0,
            overboughtThreshold = 50.0
        ).sanitized()
        assertEquals(2, dirty.period)
        assertEquals(45.0, dirty.oversoldThreshold, 0.001)
        assertEquals(55.0, dirty.overboughtThreshold, 0.001)

        // Build gently bullish closes (~67 RSI) so 35-65 filters it out while 30-70 lets it pass
        val mildUp = listOf(
            100.0, 101.0, 100.4, 101.5, 101.0, 102.2, 101.6, 102.8, 102.2, 103.5,
            102.9, 104.1, 103.6, 104.7, 104.2, 105.3, 104.9, 106.0, 105.5, 106.6
        )
        val rsi = RsiScannerFilter.evaluate(mildUp, RsiScannerFilterConfig(enabled = false)).rsiValue!!
        val tighterConfig = RsiScannerFilterConfig(
            enabled = true,
            oversoldThreshold = 35.0,
            overboughtThreshold = rsi - 1.0
        )
        val widerConfig = RsiScannerFilterConfig(
            enabled = true,
            oversoldThreshold = 25.0,
            overboughtThreshold = rsi + 5.0
        )
        assertFalse(RsiScannerFilter.evaluate(mildUp, tighterConfig).passes)
        assertTrue(RsiScannerFilter.evaluate(mildUp, widerConfig).passes)
    }

    @Test
    fun evaluateFromMap_fallsBackToClosestAvailableTimeframe() {
        val risingM15 = buildCandles((0 until 22).map { 100.0 + it * 1.5 })
        val shortM5 = buildCandles(listOf(100.0, 101.0, 102.0))
        val eval = RsiScannerFilter.evaluateFromMap(
            candlesByTimeframe = mapOf(
                Timeframe.M5 to shortM5,
                Timeframe.M15 to risingM15
            ),
            preferredTimeframe = Timeframe.M5,
            config = RsiScannerFilterConfig(enabled = true)
        )
        assertEquals(RsiZone.OVERBOUGHT, eval.zone)
        assertFalse(eval.passes)
    }

    @Test
    fun alertScannerEngine_skipsOverboughtCandlesWhenRsiFilterEnabled_andFiresWhenDisabled() = runBlocking {
        var rsiConfig = RsiScannerFilterConfig(enabled = true, period = 14, overboughtThreshold = 70.0, oversoldThreshold = 30.0)
        val engine = AlertScannerEngine(
            feedGateProvider = { ScannerFeedGateStatus.ELIGIBLE },
            depthCapabilityProvider = { DepthCapability.L1_ONLY },
            hasRealDeltaProvider = { false },
            rsiFilterConfigProvider = { rsiConfig }
        )
        // Last two closes cross 145.0 while RSI(14) is strongly overbought (> 90)
        val risingCloses = (0 until 25).map { 100.0 + it * 2.0 } // 100..148; prev=146, curr=148
        val candles = buildCandles(risingCloses)
        val rule = AlertRule(
            id = "rule-rsi-filter-test",
            name = "Breakout 147",
            condition = AlertCondition.PriceCross(BigDecimal("147")),
            actions = listOf(AlertAction.InAppNotification("Breakout")),
            scanScope = ScanScope.Watchlist,
            isEnabled = true,
            timeframe = Timeframe.M5
        )

        val blocked = engine.evaluateClosedCandle(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            closedCandles = candles,
            rules = listOf(rule),
            watchlistSymbols = setOf("RELIANCE")
        )
        assertTrue("Overbought candle must be skipped when RSI filter is enabled", blocked.isEmpty())
        assertEquals(1, engine.rsiFilteredCount.value)
        assertNull("Feed gate skipped reason must stay clean on RSI filter skips", engine.lastSkippedReason.value)

        // Oversold candle must also be skipped and increment rsiFilteredCount
        val fallingCandles = buildCandles((0 until 25).map { 200.0 - it * 2.0 }) // 200..152
        val oversoldRule = rule.copy(
            id = "rule-rsi-oversold-test",
            condition = AlertCondition.PriceCross(BigDecimal("153"))
        )
        val blockedOversold = engine.evaluateClosedCandle(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            closedCandles = fallingCandles,
            rules = listOf(oversoldRule),
            watchlistSymbols = setOf("RELIANCE")
        )
        assertTrue("Oversold candle must be skipped when RSI filter is enabled", blockedOversold.isEmpty())
        assertEquals(2, engine.rsiFilteredCount.value)

        // Disabling the RSI filter allows the exact same overbought closed bar to trigger
        rsiConfig = rsiConfig.copy(enabled = false)
        engine.resetRsiFilteredCount()
        val allowed = engine.evaluateClosedCandle(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            closedCandles = candles,
            rules = listOf(rule),
            watchlistSymbols = setOf("RELIANCE")
        )
        assertEquals(1, allowed.size)
        assertEquals(0, engine.rsiFilteredCount.value)
    }

    @Test
    fun rsiBypassOptions_allowSelectedSignalsAndExplicitRsiRulesAtExtremes() = runBlocking {
        val risingCloses = (0 until 25).map { 100.0 + it * 2.0 }
        val baseSignal = TradeSignal(
            id = "sig-bypass-test",
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            strategy = SignalStrategy.QUANT_MEAN_REVERSION,
            direction = SignalDirection.SHORT,
            timeframe = Timeframe.M5,
            entryPrice = BigDecimal("24500"),
            stopLoss = BigDecimal("24600"),
            target1 = BigDecimal("24300"),
            target2 = BigDecimal("24150"),
            riskRewardRatio = 2.0,
            confidence = SignalConfidence.MEDIUM,
            reasons = listOf("Mean reversion setup"),
            generatedAt = Instant.parse("2026-05-04T06:00:00Z"),
            expiresAt = null
        )

        // 1. Strictly blocked without bypass
        val strictCfg = RsiScannerFilterConfig(enabled = true, period = 7, overboughtThreshold = 75.0, oversoldThreshold = 25.0)
        val blocked = RsiScannerFilter.evaluateForSignal(risingCloses, baseSignal, strictCfg)
        assertFalse(blocked.passes)
        assertFalse(blocked.bypassed)

        // 2. Mean-reversion strategy bypass
        val meanRevBypass = RsiScannerFilter.evaluateForSignal(
            risingCloses,
            baseSignal,
            strictCfg.copy(bypassMeanReversionStrategies = true)
        )
        assertTrue(meanRevBypass.passes)
        assertTrue(meanRevBypass.bypassed)
        assertEquals("Mean-Reversion", meanRevBypass.bypassReason)

        // 3. High confidence / Sniper bypass
        val highConfSignal = baseSignal.copy(
            strategy = SignalStrategy.MOMENTUM_BREAKOUT,
            confidence = SignalConfidence.HIGH
        )
        val highConfBypass = RsiScannerFilter.evaluateForSignal(
            risingCloses,
            highConfSignal,
            strictCfg.copy(bypassHighConfidence = true)
        )
        assertTrue(highConfBypass.passes)
        assertTrue(highConfBypass.bypassed)

        // 4. Symbol bypass
        val symbolBypass = RsiScannerFilter.evaluateForSignal(
            risingCloses,
            baseSignal.copy(strategy = SignalStrategy.MOMENTUM_BREAKOUT),
            strictCfg.copy(bypassSymbols = setOf("NIFTY"))
        )
        assertTrue(symbolBypass.passes)
        assertTrue(symbolBypass.bypassed)
        assertEquals("Symbol Bypass", symbolBypass.bypassReason)

        // 5. Bypass All pass-through
        val bypassAll = RsiScannerFilter.evaluateForSignal(
            risingCloses,
            baseSignal.copy(strategy = SignalStrategy.MOMENTUM_BREAKOUT),
            strictCfg.copy(bypassAll = true)
        )
        assertTrue(bypassAll.passes)
        assertTrue(bypassAll.bypassed)

        // 6. AlertScannerEngine explicit RSI rule bypass
        val engine = AlertScannerEngine(
            feedGateProvider = { ScannerFeedGateStatus.ELIGIBLE },
            depthCapabilityProvider = { DepthCapability.L1_ONLY },
            hasRealDeltaProvider = { false },
            rsiFilterConfigProvider = {
                RsiScannerFilterConfig(
                    enabled = true,
                    period = 14,
                    overboughtThreshold = 70.0,
                    oversoldThreshold = 30.0,
                    bypassExplicitRsiRules = true
                )
            }
        )
        val candles = buildCandles(risingCloses)
        val explicitRsiRule = AlertRule(
            id = "rule-explicit-rsi",
            name = "RSI Overbought Alert",
            condition = AlertCondition.IndicatorThreshold(
                ind = com.example.domain.alerts.IndicatorRef(com.example.domain.alerts.IndicatorType.RSI, 14),
                op = com.example.domain.alerts.Op.GT,
                value = BigDecimal("70")
            ),
            actions = listOf(AlertAction.InAppNotification("RSI > 70")),
            scanScope = ScanScope.Watchlist,
            isEnabled = true,
            timeframe = Timeframe.M5
        )
        val hits = engine.evaluateClosedCandle(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            closedCandles = candles,
            rules = listOf(explicitRsiRule),
            watchlistSymbols = setOf("RELIANCE")
        )
        assertEquals("Explicit RSI rule must bypass global OB/OS filter when enabled", 1, hits.size)
        assertEquals(0, engine.rsiFilteredCount.value)
    }

    @Test
    fun `the unavailable reading never filters anything out`() {
        // SignalRepository returns this instead of computing RSI when the filter is switched off,
        // so it has to be inert: no value to show, and passes = true so nothing is dropped on the
        // strength of a reading that was never taken.
        val unavailable = RsiFilterEvaluation.UNAVAILABLE

        assertTrue(unavailable.passes)
        assertNull(unavailable.rsiValue)
        assertNull(unavailable.badgeLabel)
        assertFalse(unavailable.bypassed)
        assertFalse("UNAVAILABLE is not an extreme, so no bypass rule applies", unavailable.isExtreme)
        assertEquals(RsiZone.UNAVAILABLE, unavailable.zone)
    }

    @Test
    fun `too few candles yields the same inert reading as a disabled filter`() {
        val config = RsiScannerFilterConfig(enabled = true, period = 14)
        // 14 closes for a 14-period RSI is one short: `closes.size <= period` bails out.
        val evaluation = RsiScannerFilter.evaluate(List(14) { 100.0 + it }, config)

        assertEquals(RsiFilterEvaluation.UNAVAILABLE, evaluation)
    }
}
