package com.example.domain.broker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokerSafetyGateTest {

    @Test
    fun `emergency kill switch blocks all modes immediately`() {
        val verdict = BrokerSafetyGate.evaluate(
            mode = BrokerRoutingMode.PAPER_ONLY,
            gates = BrokerRiskGates(emergencyKillSwitchEngaged = true),
            currentDailyPnlInr = 0.0,
            proposedOrderValueInr = 10_000.0,
            currentOpenPositions = 0
        )
        assertFalse(verdict.allowed)
        assertNotNull(verdict.blockingReason)
    }

    @Test
    fun `live relay enforces daily loss, order value, and max position gates`() {
        val gates = BrokerRiskGates(
            maxDailyLossInr = 10_000.0,
            maxOrderValueInr = 250_000.0,
            maxOpenPositions = 4,
            emergencyKillSwitchEngaged = false
        )
        assertTrue(BrokerSafetyGate.evaluate(BrokerRoutingMode.LIVE_RELAY, gates, -2_000.0, 100_000.0, 2).allowed)
        assertFalse(BrokerSafetyGate.evaluate(BrokerRoutingMode.LIVE_RELAY, gates, -12_000.0, 100_000.0, 2).allowed)
        assertFalse(BrokerSafetyGate.evaluate(BrokerRoutingMode.LIVE_RELAY, gates, -2_000.0, 300_000.0, 2).allowed)
        assertFalse(BrokerSafetyGate.evaluate(BrokerRoutingMode.LIVE_RELAY, gates, -2_000.0, 100_000.0, 4).allowed)
    }

    @Test
    fun `broker connector registry provides real clients for Angel One, Upstox, and Kite`() {
        assertNotNull(BrokerConnectorRegistry.clientFor(BrokerTarget.ANGEL_ONE))
        assertNotNull(BrokerConnectorRegistry.clientFor(BrokerTarget.UPSTOX))
        assertNotNull(BrokerConnectorRegistry.clientFor(BrokerTarget.ZERODHA_KITE))
    }
}
