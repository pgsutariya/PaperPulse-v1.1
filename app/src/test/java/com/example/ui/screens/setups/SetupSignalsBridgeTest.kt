package com.example.ui.screens.setups

import com.example.data.score.OptionScoreService
import com.example.domain.options.FnoStructure
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.ConfluenceAlignment
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.TrackedSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SetupSignalsBridgeTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    @Test
    fun buildDataDashSignals_generatesAllFiveOptionChainTiersWithConfluenceAndExcludesPatternSetups() {
        val now = ZonedDateTime.of(2026, 12, 8, 11, 15, 0, 0, ist).toInstant().toEpochMilli()

        // Non-chain chart-pattern setup (no CHAIN: prefix, not SNIPER): must NOT appear in Data Dash.
        val nonChainPatternIntraday = TrackedSetup(
            id = "rel-intraday",
            symbol = "RELIANCE",
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "BUY KL 15m",
            trigger = 2950.0,
            stop = 2930.0,
            initialStop = 2930.0,
            target1 = 2970.0,
            target2 = 2990.0,
            target3 = 3010.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 300_000L
        )

        // Tracked chain-driven SNIPER setup under ChainSetupScope.
        val chainSniper = TrackedSetup(
            id = "nifty-sniper",
            symbol = ChainSetupScope.trackerKey("NIFTY"),
            tier = SetupTier.SNIPER,
            direction = 1,
            label = "BUY put wall 24500 · chain bullish",
            trigger = 24500.0,
            stop = 24450.0,
            initialStop = 24450.0,
            target1 = 24580.0,
            target2 = 24640.0,
            target3 = 24700.0,
            status = SetupStatus.WAITING,
            armedAtMillis = now,
            compositeScore = 58,
            strength = 78
        )

        // Strong bullish chain score with persisted factor breakdown -> generates all 5 tiers for NIFTY!
        val niftyScore = storedScore(
            underlying = "NIFTY",
            score = 58,
            label = "BULLISH",
            spot = 24540.0,
            support = 24500.0,
            resistance = 24900.0,
            daysToExpiry = 2,
            strikeStep = 50.0,
            breakdown = "pcr +0.80 · walls +0.70 · oi_flow +0.65 · max_pain +0.40",
            now = now
        )
        // Neutral range score near expiry -> produces a standalone CREDIT_SPREAD F&O plan!
        val bankNiftyNeutralScore = storedScore(
            underlying = "BANKNIFTY",
            score = 8,
            label = "NEUTRAL",
            spot = 52420.0,
            support = 52000.0,
            resistance = 52500.0,
            daysToExpiry = 3,
            strikeStep = 100.0,
            breakdown = "pcr +0.10 · walls -0.05 · oi_flow +0.12 · max_pain +0.05",
            now = now
        )
        // Neutral score far from expiry (> 7 DTE) -> FnoStructure.NONE -> should not emit a card.
        val quietFarScore = storedScore(
            underlying = "INFY",
            score = 4,
            label = "NEUTRAL",
            spot = 1850.0,
            support = 1800.0,
            resistance = 1900.0,
            daysToExpiry = 18,
            strikeStep = 20.0,
            breakdown = "pcr +0.05 · walls +0.02",
            now = now
        )

        val items = SetupsViewModel.buildDataDashSignals(
            openChainSetups = listOf(nonChainPatternIntraday, chainSniper),
            scores = listOf(niftyScore, bankNiftyNeutralScore, quietFarScore)
        )

        // Pattern setup for RELIANCE and quiet far-expiry INFY are excluded.
        assertFalse(items.any { it.symbol == "RELIANCE" })
        assertFalse(items.any { it.symbol == "INFY" })

        // NIFTY must produce all 5 option-chain tiers without duplicating the tracked SNIPER tier.
        val niftyItems = items.filter { it.symbol == "NIFTY" }
        val niftyTiers = niftyItems.mapNotNull { it.tier }.toSet()
        assertEquals(SetupTier.ordered.toSet(), niftyTiers)
        assertEquals(5, niftyItems.size)

        // Every NIFTY tier item carries agreeing factor-level Chain Confluence & F&O Structure Plan.
        for (item in niftyItems) {
            assertEquals(ConfluenceAlignment.AGREES, item.chainConfluence.alignment)
            assertEquals(4, item.chainConfluence.agreeingFactors)
            assertTrue(item.chainConfluence.factorDetails.contains("PCR"))
            assertNotNull(item.tierPlan)
            assertNotNull(item.triggerPrice)
            assertNotNull(item.stopLoss)
            assertNotNull(item.target1)
        }

        val sniperItem = niftyItems.first { it.tier == SetupTier.SNIPER }
        assertTrue(sniperItem.isSniper)
        assertTrue(sniperItem.isTracked)
        assertEquals(SetupStatus.WAITING, sniperItem.trackedStatus)
        assertEquals(FnoStructure.LONG_OPTION, sniperItem.tierPlan?.structure)
        assertTrue(sniperItem.matches(DataDashSignalFilter.SNIPER))

        val swingItem = niftyItems.first { it.tier == SetupTier.SWING }
        // 5-session Swing hold on 2 DTE switches F&O plan to FUTURES (decay cover < 2.5x).
        assertEquals(FnoStructure.FUTURES, swingItem.tierPlan?.structure)
        assertTrue(swingItem.matches(DataDashSignalFilter.SWING))
        assertTrue(swingItem.matches(DataDashSignalFilter.FUTURES))

        val spreadItem = items.first { it.symbol == "BANKNIFTY" }
        assertFalse(spreadItem.isSniper)
        assertEquals(null, spreadItem.tier)
        assertEquals(FnoStructure.CREDIT_SPREAD, spreadItem.tierPlan?.structure)
        assertEquals(52500.0, spreadItem.tierPlan?.shortStrike)
        assertEquals(52600.0, spreadItem.tierPlan?.longStrike)
        assertEquals(ConfluenceAlignment.AGREES, spreadItem.chainConfluence.alignment)
        assertTrue(spreadItem.matches(DataDashSignalFilter.CREDIT_SPREAD))
    }

    private fun storedScore(
        underlying: String,
        score: Int,
        label: String,
        spot: Double,
        support: Double,
        resistance: Double,
        daysToExpiry: Int,
        strikeStep: Double,
        breakdown: String,
        now: Long
    ) = OptionScoreService.StoredScore(
        underlying = underlying,
        expiry = "2026-12-31",
        score = score,
        label = label,
        strength = 74,
        pcr = 1.15,
        support = support,
        resistance = resistance,
        maxPain = spot,
        spot = spot,
        daysToExpiry = daysToExpiry,
        strikeStep = strikeStep,
        expectedMove = spot * 0.018,
        breakdown = breakdown,
        missingFactors = emptyList(),
        updatedAtMillis = now
    )
}
