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
}
