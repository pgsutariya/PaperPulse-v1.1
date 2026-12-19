package com.example

import com.example.domain.analysis.AlignmentAlertState
import com.example.domain.analysis.AlignmentDirection
import com.example.domain.analysis.BreadthFilterConfig
import com.example.domain.analysis.BreadthRadarBundle
import com.example.domain.analysis.ConstituentQuoteInput
import com.example.domain.analysis.IndexBreadthAlignmentEngine
import com.example.domain.analysis.McxDriverRow
import com.example.domain.analysis.TrackedIndianIndex
import com.example.domain.model.MarketSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import com.example.domain.engine.MarketClock
import kotlin.math.abs

class IndexBreadthAlignmentEngineTest {

    private fun q(sym: String, pct: Double, ltp: Double = 100.0 * (1.0 + pct / 100.0), open: Double? = null) =
        ConstituentQuoteInput(symbol = sym, ltp = ltp, prevClose = 100.0, dayOpen = open, isLive = true)

    @Test
    fun niftyBig3BullishWithWeakRestFlagsTrapDivergence() {
        val quotes = mutableMapOf(
            "HDFCBANK" to q("HDFCBANK", 1.2),
            "ICICIBANK" to q("ICICIBANK", 0.9),
            "RELIANCE" to q("RELIANCE", 0.8),
            "INFY" to q("INFY", -0.9),
            "TCS" to q("TCS", -0.7),
            "ITC" to q("ITC", -0.6),
            "LT" to q("LT", -0.8),
            "BHARTIARTL" to q("BHARTIARTL", -0.5),
            "SBIN" to q("SBIN", -0.6),
            "AXISBANK" to q("AXISBANK", -0.5),
            "KOTAKBANK" to q("KOTAKBANK", -0.7),
            "SUNPHARMA" to q("SUNPHARMA", -0.8),
            "TITAN" to q("TITAN", -1.0)
        )
        val snap = IndexBreadthAlignmentEngine.evaluateIndexBreadth(
            index = TrackedIndianIndex.NIFTY,
            spotPrice = 24000.0,
            quotesBySymbol = quotes,
            config = BreadthFilterConfig(thresholdPct = 0.50),
            nowMillis = ZonedDateTime.of(2026, 12, 18, 11, 0, 0, 0, MarketClock.IST_ZONE).toInstant().toEpochMilli()
        )
        assertEquals(AlignmentDirection.BULLISH, snap.primaryGroup.direction)
        assertTrue("Expected trap divergence when Big 3 opposes rest", snap.isTrapDivergence)
        assertEquals(AlignmentDirection.MIXED, snap.overallDirection)
    }

    @Test
    fun bankNiftyUsesBig2AndPrivateVsPsuSpread() {
        val quotes = mapOf(
            "HDFCBANK" to q("HDFCBANK", 1.0),
            "ICICIBANK" to q("ICICIBANK", 0.9),
            "KOTAKBANK" to q("KOTAKBANK", 0.8),
            "AXISBANK" to q("AXISBANK", 0.7),
            "SBIN" to q("SBIN", -0.8),
            "BANKBARODA" to q("BANKBARODA", -0.6)
        )
        val snap = IndexBreadthAlignmentEngine.evaluateIndexBreadth(
            index = TrackedIndianIndex.BANKNIFTY,
            spotPrice = 52000.0,
            quotesBySymbol = quotes,
            config = BreadthFilterConfig(thresholdPct = 0.50),
            nowMillis = ZonedDateTime.of(2026, 12, 18, 11, 30, 0, 0, MarketClock.IST_ZONE).toInstant().toEpochMilli()
        )
        assertTrue("Private - PSU spread should be positive", (snap.spreadMetricValue ?: 0.0) > 1.0)
        assertTrue("Bank divergence should flag trap", snap.isTrapDivergence)
    }

    @Test
    fun midcpNiftyUsesEqualWeightBreadthNotBig3() {
        val quotes = listOf("HAL", "BEL", "DIXON", "TRENT", "INDIGO", "VOLTAS", "LUPIN", "SRF")
            .associateWith { q(it, 0.9) }
        val snap = IndexBreadthAlignmentEngine.evaluateIndexBreadth(
            index = TrackedIndianIndex.MIDCPNIFTY,
            spotPrice = 12500.0,
            quotesBySymbol = quotes
        )
        assertEquals(AlignmentDirection.BULLISH, snap.overallDirection)
        assertEquals(100.0, snap.equalWeightBreadthPct, 1e-6)
        assertNull(snap.secondaryGroup)
    }

    @Test
    fun alertCooldownSuppressesDuplicatesAndAllowsFlipAndGuardsOpeningNoise() {
        val cfg = BreadthFilterConfig(alertsEnabled = true, suppressOpeningNoise = true, cooldownMinutes = 30)
        val openMs = ZonedDateTime.of(2026, 12, 18, 9, 17, 0, 0, MarketClock.IST_ZONE).toInstant().toEpochMilli()
        val (evOpen, _) = IndexBreadthAlignmentEngine.evaluateAlertTransition(
            "NIFTY_BIG3", "NIFTY Big 3", AlignmentDirection.BULLISH, "3/3", AlignmentAlertState(), cfg, openMs
        )
        assertNull("Should suppress during 09:15-09:20 IST opening noise", evOpen)

        val t1 = ZonedDateTime.of(2026, 12, 18, 10, 0, 0, 0, MarketClock.IST_ZONE).toInstant().toEpochMilli()
        val (ev1, s1) = IndexBreadthAlignmentEngine.evaluateAlertTransition(
            "NIFTY_BIG3", "NIFTY Big 3", AlignmentDirection.BULLISH, "3/3", AlignmentAlertState(), cfg, t1
        )
        assertNotNull(ev1)

        val (evDup, s2) = IndexBreadthAlignmentEngine.evaluateAlertTransition(
            "NIFTY_BIG3", "NIFTY Big 3", AlignmentDirection.BULLISH, "3/3", s1, cfg, t1 + 5 * 60_000L
        )
        assertNull("Same direction inside cooldown must be suppressed", evDup)

        val (evFlip, _) = IndexBreadthAlignmentEngine.evaluateAlertTransition(
            "NIFTY_BIG3", "NIFTY Big 3", AlignmentDirection.BEARISH, "3/3", s2, cfg, t1 + 6 * 60_000L
        )
        assertNotNull("Direction flip must fire immediately", evFlip)
    }

    @Test
    fun cryptoDetectsDefensiveBtcOnlyRallyAndOverheatedPerpBasis() {
        val snap = IndexBreadthAlignmentEngine.evaluateCryptoBreadth(
            btcSpot = q("BTCUSDT", 2.0, ltp = 100_000.0),
            ethSpot = q("ETHUSDT", -0.8, ltp = 3500.0),
            solSpot = q("SOLUSDT", -1.1, ltp = 210.0),
            btcPerpLtp = 100_250.0, // +25 bps stretched basis
            ethPerpLtp = 3501.0
        )
        assertNotNull(snap.btcPerpBasisBps)
        assertTrue(snap.btcPerpBasisBps!! > 20.0)
        assertNotNull(snap.warningNote)
    }

    @Test
    fun forexSyntheticUsdBasketInvertsEurGbpAndAppliesSessionGate() {
        val pairs = mapOf(
            "EURUSD" to q("EURUSD", -0.50),
            "GBPUSD" to q("GBPUSD", -0.45),
            "AUDUSD" to q("AUDUSD", -0.40),
            "USDJPY" to q("USDJPY", +0.55),
            "USDCAD" to q("USDCAD", +0.35),
            "USDCHF" to q("USDCHF", +0.30)
        )
        val overlapMs = ZonedDateTime.of(2026, 12, 18, 19, 30, 0, 0, MarketClock.IST_ZONE).toInstant().toEpochMilli()
        val snap = IndexBreadthAlignmentEngine.evaluateForexUsdBasket(pairs, thresholdPct = 0.20, nowMillis = overlapMs)
        assertEquals(AlignmentDirection.BULLISH, snap.direction)
        assertTrue(snap.usdIndexChangePct > 0.35)
        assertTrue(snap.isHighConvictionSession)
        assertEquals("USD", snap.currencyRankings.first().code)
    }

    @Test
    fun mcxGoldImportParityCalculatesFairValueAndPremiumCorrectly() {
        val drivers = listOf(
            McxDriverRow("Global Gold", "GOLD", price = 2650.0, changePct = 0.8, role = "Anchor", isLive = true),
            McxDriverRow("USD/INR", "USD/INR", price = 84.50, changePct = 0.2, role = "FX", isLive = true)
        )
        val expectedFair = (2650.0 * 84.50 / 31.1035) * 10.0 * 1.06
        val snap = IndexBreadthAlignmentEngine.evaluateMcxMacroRadar(
            drivers = drivers,
            mcxGoldLtp = expectedFair * 1.02, // 2% rich premium
            dutyFactor = 1.06
        )
        assertNotNull(snap.goldParityFairValueInr)
        assertTrue(abs(snap.goldParityFairValueInr!! - expectedFair) < 1.0)
        assertTrue("Expected ~2% premium", snap.goldParityPremiumPct!! > 1.8)
        assertEquals(AlignmentDirection.BULLISH, snap.bullionBias)
    }

    @Test
    fun signalBreadthBadgeBlocksTrapWhenGateEnabled() {
        val trapSnap = IndexBreadthAlignmentEngine.evaluateIndexBreadth(
            index = TrackedIndianIndex.NIFTY,
            spotPrice = 24000.0,
            quotesBySymbol = mapOf(
                "HDFCBANK" to q("HDFCBANK", 1.1),
                "ICICIBANK" to q("ICICIBANK", 0.9),
                "RELIANCE" to q("RELIANCE", 0.8),
                "INFY" to q("INFY", -1.0),
                "TCS" to q("TCS", -0.8),
                "ITC" to q("ITC", -0.7),
                "LT" to q("LT", -0.9)
            )
        )
        val bundle = BreadthRadarBundle(indexSnapshots = mapOf(TrackedIndianIndex.NIFTY to trapSnap))
        val badgeOff = IndexBreadthAlignmentEngine.evaluateSignalBreadthBadge(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            directionIsLong = true,
            bundle = bundle,
            config = BreadthFilterConfig(enabled = false, blockTrapDivergence = true)
        )
        assertTrue(badgeOff.isTrapWarning)
        assertTrue(badgeOff.passesFilter)

        val badgeOn = IndexBreadthAlignmentEngine.evaluateSignalBreadthBadge(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            directionIsLong = true,
            bundle = bundle,
            config = BreadthFilterConfig(enabled = true, blockTrapDivergence = true)
        )
        assertFalse(badgeOn.passesFilter)
    }
}
