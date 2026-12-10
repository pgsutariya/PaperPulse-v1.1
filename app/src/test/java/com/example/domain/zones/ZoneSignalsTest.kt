package com.example.domain.zones

import com.example.domain.alerts.AlertCondition
import com.example.domain.alerts.AlertConditionEvaluator
import com.example.domain.alerts.AlertEvaluationContext
import com.example.domain.alerts.AlertRuleCodec
import com.example.domain.alerts.ZoneEntrySide
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.Timeframe
import com.example.domain.signal.evaluators.DsZoneRetestEvaluator
import com.example.domain.signal.evaluators.MtfaSetupEvaluator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

/**
 * Zone retest and MTFA signals and the zone-entry alert, on the golden MTFA data: a rising
 * market whose 15-minute chart ends with a fresh DBR at 1449.72–1451.42. Expected values were
 * worked out with the JS twin of the engine.
 */
class ZoneSignalsTest {

    private val data by lazy {
        Json.parseToJsonElement(javaClass.classLoader!!.getResource("zones/golden.json")!!.readText())
            .jsonObject.getValue("mtfaData").jsonObject
    }

    private fun candles(e: JsonElement): List<Candle> = e.jsonArray.map { row ->
        val r = row.jsonArray
        Candle(
            Instant.ofEpochMilli(r[0].jsonPrimitive.long),
            r[1].jsonPrimitive.double, r[2].jsonPrimitive.double, r[3].jsonPrimitive.double,
            r[4].jsonPrimitive.double, r[5].jsonPrimitive.double
        )
    }

    private val daily by lazy { candles(data.getValue("htf")) }
    private val m75 by lazy { candles(data.getValue("itf")) }
    private val m15 by lazy { candles(data.getValue("ltf")) }

    /** The 15-minute series plus one candle whose body comes back to the DBR's proximal line. */
    private val m15Retest by lazy {
        m15 + Candle(m15.last().timestamp.plusSeconds(900), 1456.0, 1456.5, 1450.0, 1451.0, 1000.0)
    }

    private fun context(m15Series: List<Candle>, ltp: Double, real: Set<Timeframe>) = SignalContext(
        symbol = "TEST",
        segment = MarketSegment.NSE,
        candlesByTimeframe = mapOf(Timeframe.D1 to daily, Timeframe.M75 to m75, Timeframe.M15 to m15Series),
        currentLtp = BigDecimal.valueOf(ltp),
        realHistory = real
    )

    private val allReal = setOf(Timeframe.D1, Timeframe.M75, Timeframe.M15)

    @Test
    fun `latest retest finds the fresh DBR the last candle came back to`() {
        val hits = ZoneSignals.latestRetests(m15Retest, maxPriorTests = 0)
        assertEquals(1, hits.size)
        val hit = hits.single()
        assertEquals(ZonePattern.DBR, hit.zone.pattern)
        assertEquals(1451.42, hit.zone.proximal, 1e-9)
        assertEquals(0, hit.priorTests)
        assertEquals(7.0, hit.scoreBefore, 1e-9)
        assertTrue(ZoneSignals.latestRetests(m15, maxPriorTests = 0).isEmpty())
    }

    @Test
    fun `D-S zone retest signal fires on the first retest with MTFA agreeing`() {
        val s = DsZoneRetestEvaluator().evaluate(context(m15Retest, 1451.2, allReal))
        assertNotNull(s)
        s!!
        assertEquals(SignalStrategy.DS_ZONE_RETEST, s.strategy)
        assertEquals(SignalDirection.LONG, s.direction)
        assertEquals(Timeframe.M15, s.timeframe)
        assertEquals(1451.42, s.entryPrice.toDouble(), 0.005)
        assertEquals(1448.99, s.stopLoss.toDouble(), 0.005)
        assertEquals(1456.27, s.target1.toDouble(), 0.005)
        assertEquals(1458.70, s.target2.toDouble(), 0.005)
        assertEquals(SignalConfidence.MEDIUM, s.confidence) // MTFA DIT reads Moderate here
        assertTrue(s.reasons.any { it.contains("MTFA DIT") })
    }

    @Test
    fun `zone signals stay silent on placeholder history or when price has run away`() {
        assertNull(DsZoneRetestEvaluator().evaluate(context(m15Retest, 1451.2, emptySet())))
        assertNull(DsZoneRetestEvaluator().evaluate(context(m15Retest, 1451.2, setOf(Timeframe.M15))))
        assertNull(DsZoneRetestEvaluator().evaluate(context(m15Retest, 1470.0, allReal)))
        assertNull(MtfaSetupEvaluator().evaluate(context(m15, 1452.0, emptySet())))
        assertNull(MtfaSetupEvaluator().evaluate(context(m15, 1471.3, allReal)))
    }

    @Test
    fun `MTFA setup signal fires on a Strong read with price near the entry`() {
        val s = MtfaSetupEvaluator().evaluate(context(m15, 1452.0, allReal))
        assertNotNull(s)
        s!!
        assertEquals(SignalStrategy.MTFA_SETUP, s.strategy)
        assertEquals(SignalDirection.LONG, s.direction)
        assertEquals(Timeframe.M15, s.timeframe)
        assertEquals(1451.42, s.entryPrice.toDouble(), 0.005)
        assertEquals(1456.27, s.target1.toDouble(), 0.005)
        assertTrue(s.target2 >= s.target1)
        assertEquals(2.0, s.riskRewardRatio, 1e-9)
        assertTrue(s.reasons.first().startsWith("MTFA DIT"))
    }

    @Test
    fun `75-minute frame is built from 15-minute history when none is stored`() {
        val frames = ZoneSignals.mtfaFrames(MtfaPreset.DIT, mapOf(Timeframe.D1 to daily, Timeframe.M15 to m15), MarketSegment.NSE) {
            it == Timeframe.D1 || it == Timeframe.M15
        }
        assertNotNull(frames)
        assertTrue(frames!!.second.size >= 30)
        assertNull(ZoneSignals.mtfaFrames(MtfaPreset.DIT, mapOf(Timeframe.D1 to daily, Timeframe.M15 to m15), MarketSegment.NSE) { it == Timeframe.D1 })
    }

    @Test
    fun `zone-entry alert triggers on entry, honours side and score, and needs real history`() {
        fun ctx(real: Boolean) = AlertEvaluationContext("TEST", MarketSegment.NSE, Timeframe.M15, m15Retest, hasRealHistory = real)
        val hit = AlertConditionEvaluator.evaluate(AlertCondition.ZoneEntry(ZoneEntrySide.DEMAND, 5.0), ctx(true))
        assertTrue(hit.triggered)
        assertEquals(OrderSide.BUY, hit.suggestedSide)
        assertTrue(hit.conditionSnapshot.contains("DBR demand zone"))
        assertFalse(AlertConditionEvaluator.evaluate(AlertCondition.ZoneEntry(ZoneEntrySide.SUPPLY, 5.0), ctx(true)).triggered)
        assertFalse(AlertConditionEvaluator.evaluate(AlertCondition.ZoneEntry(ZoneEntrySide.ANY, 7.5), ctx(true)).triggered)
        val blocked = AlertConditionEvaluator.evaluate(AlertCondition.ZoneEntry(), ctx(false))
        assertFalse(blocked.triggered)
        assertNotNull(blocked.blockedReason)
    }

    @Test
    fun `zone-entry alert survives storage`() {
        val c = AlertCondition.ZoneEntry(ZoneEntrySide.SUPPLY, 6.5)
        assertEquals(c, AlertRuleCodec.decodeCondition(AlertRuleCodec.encodeCondition(c)))
    }
}
