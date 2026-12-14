package com.example.data.feed.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AngelOnePriceFeedAuditTest {

    @Test
    fun `static token map includes Indian spot indices and cash equities`() {
        val tokensBySymbol = AngelOnePriceFeed.TOKEN_MAP.associateBy { it.symbol }
        assertEquals("99926000", tokensBySymbol["NIFTY"]?.token)
        assertEquals(1, tokensBySymbol["NIFTY"]?.exchangeType)
        assertEquals("99926009", tokensBySymbol["BANKNIFTY"]?.token)
        assertEquals("99926037", tokensBySymbol["FINNIFTY"]?.token)
        assertEquals("99926074", tokensBySymbol["MIDCPNIFTY"]?.token)
        assertEquals("99926013", tokensBySymbol["NIFTYNXT50"]?.token)
        assertEquals("99919000", tokensBySymbol["SENSEX"]?.token)
        assertEquals(3, tokensBySymbol["SENSEX"]?.exchangeType)
        assertEquals("99919012", tokensBySymbol["BANKEX"]?.token)
        assertEquals("2885", tokensBySymbol["RELIANCE"]?.token)
    }

    @Test
    fun `option greek and login endpoints use distinct primary and fallback HTTPS hosts`() {
        val greekHosts = AngelOnePriceFeed.OPTION_GREEK_ENDPOINTS
        assertEquals(2, greekHosts.distinct().size)
        assertTrue(greekHosts.all { it.startsWith("https://") })

        val loginHosts = AngelOnePriceFeed.LOGIN_ENDPOINTS
        assertEquals(2, loginHosts.distinct().size)
        assertTrue(loginHosts.all { it.startsWith("https://") })
    }

    @Test
    fun `session fingerprint invalidates on totp or pin change and never exposes raw secrets`() {
        val base = BrokerFeedSettings(
            angelOneApiKey = "TESTKEY99",
            angelOneClientCode = "C12345",
            angelOnePin = "4321",
            angelOneTotpSecret = "JBSWY3DPEHPK3PXP"
        )
        val changedTotp = base.copy(angelOneTotpSecret = "KRSXG5CTMVRXEZLU")
        val changedPin = base.copy(angelOnePin = "9876")
        val whitespaceNormalized = base.copy(
            angelOneApiKey = "  TESTKEY99  ",
            angelOneClientCode = " c12345 ",
            angelOneTotpSecret = " jbswy3dpehpk3pxp "
        )

        val fpBase = AngelOnePriceFeed.buildSessionFingerprint(base)
        val fpTotp = AngelOnePriceFeed.buildSessionFingerprint(changedTotp)
        val fpPin = AngelOnePriceFeed.buildSessionFingerprint(changedPin)
        val fpNorm = AngelOnePriceFeed.buildSessionFingerprint(whitespaceNormalized)

        assertEquals(64, fpBase.length)
        assertEquals(fpBase, fpNorm)
        assertTrue(fpBase != fpTotp)
        assertTrue(fpBase != fpPin)
        assertFalse(fpBase.contains("TESTKEY99"))
        assertFalse(fpBase.contains("4321"))
        assertFalse(fpBase.contains("JBSWY3DPEHPK3PXP"))
    }

    @Test
    fun `ipv4 preferred dns orders ipv4 addresses before ipv6 while keeping fallback`() {
        val v6First = java.net.InetAddress.getByAddress(
            "apiconnect.angelone.in",
            byteArrayOf(0x26, 0x06, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        )
        val v4 = java.net.InetAddress.getByAddress(
            "apiconnect.angelone.in",
            byteArrayOf(104, 18, 22, 5)
        )
        val v6Second = java.net.InetAddress.getByAddress(
            "apiconnect.angelone.in",
            byteArrayOf(0x26, 0x06, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2)
        )

        val ordered = Ipv4PreferredDns.orderAddresses(listOf(v6First, v4, v6Second))
        assertEquals(3, ordered.size)
        assertTrue(ordered[0] is java.net.Inet4Address)
        assertEquals(v4, ordered[0])
        assertEquals(v6First, ordered[1])
        assertEquals(v6Second, ordered[2])
    }

    @Test
    fun `option score systemic failure detector flags auth rate limit and network timeouts`() {
        assertTrue(com.example.data.score.OptionScoreService.isSystemicBrokerFailure("Angel One login failed: Invalid TOTP"))
        assertTrue(com.example.data.score.OptionScoreService.isSystemicBrokerFailure("HTTP 403 Access Denied / rate limit"))
        assertTrue(com.example.data.score.OptionScoreService.isSystemicBrokerFailure("Timed out downloading Angel One Scrip Master"))
        assertFalse(com.example.data.score.OptionScoreService.isSystemicBrokerFailure("Thin option chain for IDEA (2 strikes)"))
        assertFalse(com.example.data.score.OptionScoreService.isSystemicBrokerFailure(null))
    }

    @Test
    fun `manual Data Dash scan budget covers core indices without blocking on full rotating tail`() {
        val budget = com.example.data.scan.ScheduledScanRunner.MANUAL_SCAN_CALL_BUDGET
        val chains = com.example.domain.options.ChainRefreshPlan.chainsAffordable(budget)
        assertEquals(8, chains)
    }
}
