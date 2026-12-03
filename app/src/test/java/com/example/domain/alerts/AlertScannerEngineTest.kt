package com.example.domain.alerts

import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.depth.DepthCapability
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.pattern.PatternType
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class AlertScannerEngineTest {

    private fun buildRisingCandles(count: Int, startPrice: Double = 100.0, step: Double = 2.0, delta: Double? = null): List<Candle> {
        val t0 = Instant.parse("2026-05-04T04:00:00Z")
        return (0 until count).map { i ->
            val close = startPrice + i * step
            Candle(
                timestamp = t0.plusSeconds(i * 300L),
                open = close - 0.5,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 1000.0,
                delta = delta
            )
        }
    }

    @Test
    fun evaluator_allSixAlertConditions_evaluateDeclaratively() {
        val base = Instant.parse("2026-05-04T04:00:00Z")
        // 1. IndicatorCross: flat/down then sharp jump so EMA(3) crosses above EMA(8) on last bar
        val crossCloses = listOf(105.0, 104.0, 103.0, 102.0, 101.0, 100.0, 99.5, 99.0, 98.5, 99.0, 108.0)
        val crossCandles = crossCloses.mapIndexed { idx, c ->
            Candle(base.plusSeconds(idx * 300L), c - 0.5, c + 1.0, c - 1.0, c, 500.0)
        }
        val crossCtx = AlertEvaluationContext("RELIANCE", MarketSegment.NSE, Timeframe.M5, crossCandles)
        val crossRes = AlertConditionEvaluator.evaluate(
            AlertCondition.IndicatorCross(IndicatorRef(IndicatorType.EMA, 3), IndicatorRef(IndicatorType.EMA, 8)),
            crossCtx
        )
        assertTrue("EMA(3) should cross above EMA(8) on breakout candle", crossRes.triggered)

        // 2. IndicatorThreshold: RSI(14) > 70 on monotonic uptrend
        val rising = buildRisingCandles(25, startPrice = 100.0, step = 1.5)
        val risingCtx = AlertEvaluationContext("TCS", MarketSegment.NSE, Timeframe.M5, rising)
        val rsiRes = AlertConditionEvaluator.evaluate(
            AlertCondition.IndicatorThreshold(IndicatorRef(IndicatorType.RSI, 14), Op.GT, BigDecimal("70")),
            risingCtx
        )
        assertTrue("Steady uptrend must trigger RSI(14) > 70", rsiRes.triggered)

        // 3. DeltaThreshold on real-delta Crypto segment
        val cryptoCandles = buildRisingCandles(5, startPrice = 65000.0, step = 20.0, delta = 125.0)
        val cryptoCtx = AlertEvaluationContext(
            symbol = "BTCUSDT",
            segment = MarketSegment.CRYPTO,
            timeframe = Timeframe.M5,
            closedCandles = cryptoCandles,
            depthCapability = DepthCapability.L2,
            hasRealDelta = true
        )
        val deltaRes = AlertConditionEvaluator.evaluate(
            AlertCondition.DeltaThreshold(Op.GT, BigDecimal("100")),
            cryptoCtx
        )
        assertTrue("Crypto real-delta candle (125 > 100) must trigger", deltaRes.triggered)

        // 4. PriceCross above 120
        val priceCandles = listOf(
            Candle(base, 118.0, 119.5, 117.5, 119.0, 500.0),
            Candle(base.plusSeconds(300), 119.0, 122.0, 119.0, 121.5, 800.0)
        )
        val priceRes = AlertConditionEvaluator.evaluate(
            AlertCondition.PriceCross(BigDecimal("120.00")),
            AlertEvaluationContext("INFY", MarketSegment.NSE, Timeframe.M5, priceCandles)
        )
        assertTrue("Close crossing from 119 to 121.5 must trigger PriceCross(120)", priceRes.triggered)

        // 5. PatternDetected
        val patCtx = AlertEvaluationContext(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M30,
            closedCandles = priceCandles,
            detectedPatterns = setOf(PatternType.BLOCK)
        )
        assertTrue(AlertConditionEvaluator.evaluate(AlertCondition.PatternDetected(PatternType.BLOCK), patCtx).triggered)
        assertFalse(AlertConditionEvaluator.evaluate(AlertCondition.PatternDetected(PatternType.CZC), patCtx).triggered)

        // 6. Custom declarative DSL (AND / OR)
        val dslRes = AlertConditionEvaluator.evaluate(
            AlertCondition.Custom("RSI(14) > 70 AND CLOSE > EMA(5)"),
            risingCtx
        )
        assertTrue("Valid custom DSL should evaluate declaratively", dslRes.triggered)
        assertTrue(AlertConditionEvaluator.validateCustomExpression("INVALID SYNTAX HERE").isFailure)
    }

    @Test
    fun deltaThreshold_isBlockedOnNonDeltaIndianSegments_andAllowedOnCrypto() {
        val candles = buildRisingCandles(5, startPrice = 2900.0, step = 5.0, delta = 200.0)
        val nseCtx = AlertEvaluationContext(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M5,
            closedCandles = candles,
            depthCapability = DepthCapability.L1_ONLY,
            hasRealDelta = false
        )

        val blocked = AlertConditionEvaluator.evaluate(
            AlertCondition.DeltaThreshold(Op.GT, BigDecimal("50")),
            nseCtx
        )
        assertFalse("Delta alerts MUST be blocked on NSE L1_ONLY feed", blocked.triggered)
        assertNotNull(blocked.blockedReason)

        val dslBlocked = AlertConditionEvaluator.evaluate(
            AlertCondition.Custom("DELTA > 50"),
            nseCtx
        )
        assertFalse("Custom DSL referencing DELTA MUST also respect real-delta gate", dslBlocked.triggered)
    }

    @Test
    fun scannerEngine_respectsMultiFeedSafetyGate_andDeduplicatesPerBar() = runBlocking {
        var gate = ScannerFeedGateStatus.FEED_LOST
        val engine = AlertScannerEngine(
            feedGateProvider = { gate },
            depthCapabilityProvider = { DepthCapability.L1_ONLY },
            hasRealDeltaProvider = { false }
        )
        val rule = AlertRule(
            id = "rule-1",
            name = "Price Breakout 120",
            condition = AlertCondition.PriceCross(BigDecimal("120")),
            actions = listOf(AlertAction.InAppNotification("Breakout")),
            scanScope = ScanScope.Watchlist,
            isEnabled = true,
            timeframe = Timeframe.M5
        )
        val base = Instant.parse("2026-05-04T04:00:00Z")
        val candles = listOf(
            Candle(base, 118.0, 119.5, 117.5, 119.0, 500.0),
            Candle(base.plusSeconds(300), 119.0, 122.0, 119.0, 121.5, 800.0)
        )

        // FEED_LOST -> MUST NOT trigger
        val lostHits = engine.evaluateClosedCandle("RELIANCE", MarketSegment.NSE, Timeframe.M5, candles, listOf(rule), setOf("RELIANCE"))
        assertTrue(lostHits.isEmpty())
        assertTrue(engine.lastSkippedReason.value.orEmpty().contains("FEED LOST"))

        // DELAYED -> MUST NOT trigger
        gate = ScannerFeedGateStatus.DELAYED
        val delayedHits = engine.evaluateClosedCandle("RELIANCE", MarketSegment.NSE, Timeframe.M5, candles, listOf(rule), setOf("RELIANCE"))
        assertTrue(delayedHits.isEmpty())
        assertTrue(engine.lastSkippedReason.value.orEmpty().contains("DELAYED"))

        // ELIGIBLE -> triggers once, and second call for same closed bar is deduplicated
        gate = ScannerFeedGateStatus.ELIGIBLE
        val eligibleHits1 = engine.evaluateClosedCandle("RELIANCE", MarketSegment.NSE, Timeframe.M5, candles, listOf(rule), setOf("RELIANCE"))
        assertEquals(1, eligibleHits1.size)
        val eligibleHits2 = engine.evaluateClosedCandle("RELIANCE", MarketSegment.NSE, Timeframe.M5, candles, listOf(rule), setOf("RELIANCE"))
        assertTrue("Duplicate evaluation on identical closed candle must not re-fire", eligibleHits2.isEmpty())
    }

    @Test
    fun webhookDispatcher_sendsOpenAlgoJsonFormat_andRuleRoomMappersRoundTrip() = runBlocking {
        var dispatchedUrl: String? = null
        var dispatchedPayload: OpenAlgoWebhookPayload? = null
        val fakeDispatcher = object : AlertWebhookDispatcher {
            override suspend fun dispatch(url: String, payload: OpenAlgoWebhookPayload): Result<Int> {
                dispatchedUrl = url
                dispatchedPayload = payload
                return Result.success(200)
            }
        }

        val engine = AlertScannerEngine(
            feedGateProvider = { ScannerFeedGateStatus.ELIGIBLE },
            depthCapabilityProvider = { DepthCapability.L2 },
            hasRealDeltaProvider = { true },
            webhookDispatcher = fakeDispatcher
        )

        val rule = AlertRule(
            id = "rule-hook",
            name = "BTC Breakout Hook",
            condition = AlertCondition.PriceCross(BigDecimal("65000")),
            actions = listOf(
                AlertAction.Webhook(
                    url = "https://openalgo.example.local/api/v1/placeorder",
                    strategyName = "PaperPulseMomentum",
                    actionSide = "BUY",
                    product = "MIS",
                    quantity = 2
                )
            ),
            scanScope = ScanScope.SpecificInstruments(setOf("BTCUSDT")),
            isEnabled = true,
            timeframe = Timeframe.M5,
            createdAtMillis = 1_700_000_000_000L
        )

        // Verify Room Entity round-trip via AlertRuleCodec
        val restoredRule = rule.toEntity().toDomain()
        assertEquals(rule.id, restoredRule.id)
        assertEquals(rule.name, restoredRule.name)
        assertEquals(rule.condition, restoredRule.condition)
        assertEquals(rule.actions, restoredRule.actions)
        assertEquals(rule.scanScope, restoredRule.scanScope)

        val base = Instant.parse("2026-05-04T04:00:00Z")
        val candles = listOf(
            Candle(base, 64800.0, 64950.0, 64700.0, 64900.0, 10.0),
            Candle(base.plusSeconds(300), 64900.0, 65200.0, 64900.0, 65150.0, 15.0)
        )

        val events = engine.evaluateClosedCandle("BTCUSDT", MarketSegment.CRYPTO, Timeframe.M5, candles, listOf(rule), emptySet())
        assertEquals(1, events.size)
        assertEquals("https://openalgo.example.local/api/v1/placeorder", dispatchedUrl)
        assertNotNull(dispatchedPayload)

        val encodedJson = AlertRuleCodec.encodeWebhookPayload(dispatchedPayload!!)
        val parsed = Json.parseToJsonElement(encodedJson).jsonObject
        assertEquals("PaperPulseMomentum", parsed["strategy"]?.jsonPrimitive?.content)
        assertEquals("BTCUSDT", parsed["symbol"]?.jsonPrimitive?.content)
        assertEquals("BUY", parsed["action"]?.jsonPrimitive?.content)
        assertEquals("CRYPTO", parsed["exchange"]?.jsonPrimitive?.content)
        assertEquals("MIS", parsed["product"]?.jsonPrimitive?.content)
        assertEquals("2", parsed["quantity"]?.jsonPrimitive?.content)

        // Verify AlertEventEntity round-trip
        val restoredEvent = events.single().toEntity().toDomain()
        assertEquals(events.single().ruleName, restoredEvent.ruleName)
        assertEquals(events.single().conditionSnapshot, restoredEvent.conditionSnapshot)
        assertEquals(OrderSide.BUY, restoredEvent.suggestedSide)
        assertFalse(AlertScannerEngine.isValidWebhookUrl("ftp://invalid-scheme"))
    }
}
