package com.example

import com.example.domain.broker.BrokerRouterConfig
import com.example.domain.broker.BrokerRouterEngine
import com.example.domain.broker.BrokerRoutingMode
import com.example.domain.broker.BrokerTarget
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.model.MarketSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokerRouterAndToolHubCompleteTest {

    @Test
    fun staticIpv4Validation_acceptsPublicAndRejectsLoopbackOrMalformed() {
        assertTrue(BrokerRouterEngine.isValidStaticIpv4("203.0.113.10"))
        assertTrue(BrokerRouterEngine.isValidStaticIpv4("13.232.45.89"))
        assertFalse(BrokerRouterEngine.isValidStaticIpv4("127.0.0.1"))
        assertFalse(BrokerRouterEngine.isValidStaticIpv4("0.0.0.0"))
        assertFalse(BrokerRouterEngine.isValidStaticIpv4("224.0.0.1"))
        assertFalse(BrokerRouterEngine.isValidStaticIpv4("999.1.1.1"))
        assertFalse(BrokerRouterEngine.isValidStaticIpv4("not-an-ip"))
    }

    @Test
    fun relayEndpointValidation_enforcesHttpsOutsideLocalhost() {
        assertTrue(BrokerRouterEngine.isValidRelayEndpoint("https://relay.example.com"))
        assertTrue(BrokerRouterEngine.isValidRelayEndpoint("http://localhost:8080"))
        assertTrue(BrokerRouterEngine.isValidRelayEndpoint("http://127.0.0.1:9000"))
        assertFalse(BrokerRouterEngine.isValidRelayEndpoint("http://relay.example.com"))
        assertFalse(BrokerRouterEngine.isValidRelayEndpoint("ftp://relay.example.com"))
        assertEquals("https://relay.example.com/health", BrokerRouterEngine.buildHealthCheckUrl("https://relay.example.com/"))
    }

    @Test
    fun sebiChecklistAndPayloadPreview_validateLiveModeAndFreezeSplit() {
        val ready = BrokerRouterConfig(
            relayBaseUrl = "https://relay.example.com",
            staticIpv4 = "13.232.45.89",
            algoIdTag = "PP_SNIPER",
            mode = BrokerRoutingMode.LIVE_RELAY,
            maxOrdersPerSecond = 5,
            killSwitchArmed = true,
            nseRoute = BrokerTarget.ANGEL_ONE
        )
        assertTrue(BrokerRouterEngine.evaluateSebiReadiness(ready).all { it.passed })

        val preview = BrokerRouterEngine.buildRelayPayloadPreview(
            config = ready,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            side = "BUY",
            quantity = 3_510L,
            limitPrice = 24_200.0
        )
        assertTrue(preview.contains("\"autoSplitLegs\": 2"))
        assertTrue(preview.contains("\"freezeLimit\": 1755"))
        assertTrue(preview.contains("\"brokerTarget\": \"ANGEL_ONE\""))

        val unsafe = ready.copy(killSwitchArmed = false, staticIpv4 = "127.0.0.1")
        assertFalse(BrokerRouterEngine.evaluateSebiReadiness(unsafe).all { it.passed })
    }

    @Test
    fun toolHubRegistry_isNow100PercentLive() {
        val (live, total) = ToolHubRegistry.totalLiveCount()
        assertEquals(53, total)
        assertEquals(53, live)
        assertTrue(ToolHubRegistry.items.all { it.destination != null })
    }
}
