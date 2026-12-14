package com.example.ui.screens.setups

import com.example.data.score.OptionScoreService
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.options.FnoStructure
import com.example.domain.options.HeroZeroWindow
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
import java.math.BigDecimal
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

        // NIFTY (2d DTE) must produce all 5 regular option-chain tiers (Hero Zero is 0d DTE only).
        val niftyItems = items.filter { it.symbol == "NIFTY" }
        val niftyTiers = niftyItems.mapNotNull { it.tier }.toSet()
        val expectedRegularTiers = setOf(
            SetupTier.TRADE,
            SetupTier.INTRADAY,
            SetupTier.SCALP,
            SetupTier.SNIPER,
            SetupTier.SWING
        )
        assertEquals(expectedRegularTiers, niftyTiers)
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

    @Test
    fun buildDataDashSignals_movesStopLossToCostForActiveSwingAndTradeAtFiftyPercentMove() {
        val now = ZonedDateTime.of(2026, 12, 8, 11, 30, 0, 0, ist).toInstant().toEpochMilli()

        // Active SWING long: entry 24500, initialStop 24350, T1 24640 -> 50% progress is 24570.
        val activeSwing = TrackedSetup(
            id = "nifty-swing-active",
            symbol = ChainSetupScope.trackerKey("NIFTY"),
            tier = SetupTier.SWING,
            direction = 1,
            label = "BUY F&O cycle swing · 3d DTE",
            trigger = 24_500.0,
            stop = 24_350.0,
            initialStop = 24_350.0,
            target1 = 24_640.0,
            target2 = 24_745.0,
            target3 = 24_850.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 600_000L,
            triggeredAtMillis = now - 300_000L
        )
        // Waiting TRADE long: even though live LTP 24575 is above entry, it has NOT triggered yet.
        val waitingTrade = activeSwing.copy(
            id = "nifty-trade-waiting",
            tier = SetupTier.TRADE,
            label = "BUY chain pullback",
            status = SetupStatus.WAITING,
            triggeredAtMillis = null
        )
        // Active TRADE short on BANKNIFTY: entry 50000, stop 50200, T1 49840 -> 50% progress is 49920.
        val activeTradeShort = TrackedSetup(
            id = "bn-trade-active",
            symbol = ChainSetupScope.trackerKey("BANKNIFTY"),
            tier = SetupTier.TRADE,
            direction = -1,
            label = "SELL chain pullback",
            trigger = 50_000.0,
            stop = 50_200.0,
            initialStop = 50_200.0,
            target1 = 49_840.0,
            target2 = 49_720.0,
            target3 = 49_600.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 600_000L,
            triggeredAtMillis = now - 300_000L
        )

        val quotes = mapOf(
            "NIFTY 50" to Instrument(
                symbol = "NIFTY 50",
                displayName = "NIFTY 50",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("24575.00"),
                previousClose = BigDecimal("24450.00"),
                dayHigh = BigDecimal("24600.00"),
                dayLow = BigDecimal("24400.00"),
                volume = 1_000_000L
            ),
            "NIFTY BANK" to Instrument(
                symbol = "NIFTY BANK",
                displayName = "NIFTY BANK",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("49915.00"),
                previousClose = BigDecimal("50050.00"),
                dayHigh = BigDecimal("50100.00"),
                dayLow = BigDecimal("49880.00"),
                volume = 800_000L
            )
        )

        val items = SetupsViewModel.buildDataDashSignals(
            openChainSetups = listOf(activeSwing, waitingTrade, activeTradeShort),
            scores = emptyList(),
            quotesBySymbol = quotes
        )

        val swingItem = items.first { it.id.endsWith("nifty-swing-active") }
        assertTrue("Active SWING at 50%+ move must show stop at cost", swingItem.isStopAtCost)
        assertEquals(24_500.0, swingItem.stopLoss!!, 1e-9)
        assertEquals(24_350.0, swingItem.initialStopLoss!!, 1e-9)

        val waitingTradeItem = items.first { it.id.endsWith("nifty-trade-waiting") }
        assertFalse("Untriggered WAITING limit setup must keep original stop", waitingTradeItem.isStopAtCost)
        assertEquals(24_350.0, waitingTradeItem.stopLoss!!, 1e-9)

        val shortTradeItem = items.first { it.id.endsWith("bn-trade-active") }
        assertTrue("Active SHORT TRADE at 50%+ move must show stop at cost", shortTradeItem.isStopAtCost)
        assertEquals(50_000.0, shortTradeItem.stopLoss!!, 1e-9)
        assertEquals(50_200.0, shortTradeItem.initialStopLoss!!, 1e-9)
    }

    @Test
    fun buildDataDashSignals_emitsHeroZeroGammaTicketOnExpiryDayAndBuildsExpiryRadarOnNonExpiryDays() {
        val now = ZonedDateTime.of(2026, 12, 10, 14, 50, 0, 0, ist).toInstant().toEpochMilli()

        val expiryNifty = storedScore(
            underlying = "NIFTY",
            score = 62,
            label = "BULLISH",
            spot = 24_585.0,
            support = 24_450.0,
            resistance = 24_600.0,
            daysToExpiry = 0,
            strikeStep = 50.0,
            breakdown = "pcr +0.80 · walls +0.75 · oi_flow +0.85 · max_pain +0.40",
            now = now
        )
        val bankNifty1d = storedScore(
            underlying = "BANKNIFTY",
            score = -48,
            label = "BEARISH",
            spot = 52_100.0,
            support = 52_000.0,
            resistance = 52_500.0,
            daysToExpiry = 1,
            strikeStep = 100.0,
            breakdown = "pcr -0.70 · walls -0.60 · oi_flow -0.75",
            now = now
        )
        val finNifty3d = storedScore(
            underlying = "FINNIFTY",
            score = 42,
            label = "BULLISH",
            spot = 23_400.0,
            support = 23_300.0,
            resistance = 23_600.0,
            daysToExpiry = 3,
            strikeStep = 50.0,
            breakdown = "pcr +0.60 · walls +0.55 · oi_flow +0.65",
            now = now
        )

        val items = SetupsViewModel.buildDataDashSignals(
            openChainSetups = emptyList(),
            scores = listOf(expiryNifty, bankNifty1d, finNifty3d)
        )

        val heroZeroItems = items.filter { it.matches(DataDashSignalFilter.HERO_ZERO) }
        assertEquals("Only 0d DTE NIFTY should produce a live Hero Zero card", 1, heroZeroItems.size)
        val hzItem = heroZeroItems.single()
        assertEquals("NIFTY", hzItem.symbol)
        assertTrue(hzItem.isHeroZero)
        val plan = requireNotNull(hzItem.heroZeroPlan)
        assertTrue(plan.isLiveExpiryDay)
        assertEquals("CE", plan.optionType)
        assertTrue(plan.contractLabel.startsWith("NIFTY "))
        assertTrue(plan.target1xPremium > plan.estimatedOptionPremium)
        assertTrue(plan.target2xPremium > plan.target1xPremium)
        assertTrue(plan.target3xPremium > plan.target2xPremium)
        assertTrue(plan.target4xPremium > plan.target3xPremium)
        assertTrue(plan.target5xPremium > plan.target4xPremium)
        assertTrue(plan.target5Spot > plan.target4Spot && plan.target4Spot > plan.target3Spot && plan.target3Spot > plan.target2Spot && plan.target2Spot > plan.target1Spot)

        // Upcoming Expiry Radar excludes 0d DTE and sorts nearest upcoming expiry first (1d BANKNIFTY before 3d FINNIFTY).
        val radar = SetupsViewModel.buildUpcomingHeroZeroWatch(listOf(expiryNifty, finNifty3d, bankNifty1d))
        assertEquals(2, radar.size)
        assertEquals("BANKNIFTY", radar[0].underlying)
        assertEquals(1, radar[0].daysToExpiry)
        assertEquals("PE", radar[0].optionType)
        assertEquals(HeroZeroWindow.UPCOMING_EXPIRY, radar[0].window)
        assertFalse(radar[0].isLiveExpiryDay)
        assertEquals("FINNIFTY", radar[1].underlying)
        assertEquals(3, radar[1].daysToExpiry)
        assertEquals("CE", radar[1].optionType)

        // Upcoming Hero Zero cards use the same DataDashSignalItem model as every other signal.
        val upcomingCards = SetupsViewModel.buildUpcomingHeroZeroSignalItems(listOf(expiryNifty, finNifty3d, bankNifty1d))
        assertEquals(2, upcomingCards.size)
        val bnCard = upcomingCards[0]
        assertEquals("BANKNIFTY", bnCard.symbol)
        assertEquals(SetupTier.HERO_ZERO, bnCard.tier)
        assertNotNull(bnCard.triggerPrice)
        assertNotNull(bnCard.stopLoss)
        assertNotNull(bnCard.target1)
        assertNotNull(bnCard.target2)
        assertNotNull(bnCard.target3)
        assertNotNull(bnCard.heroZeroPlan)
        assertEquals(1, bnCard.daysToExpiry)
    }

    @Test
    fun buildDataDashSignals_trailsStopHalfRBehindLiveBestPriceAfterT1AcrossAllTiers() {
        val now = ZonedDateTime.of(2026, 12, 8, 12, 0, 0, 0, ist).toInstant().toEpochMilli()

        // AT_T1 INTRADAY long: entry 24500, initialStop 24400 (1R = 100, 0.5R = 50), T1 24620, T2 24720, T3 24820.
        // Live spot pushed to 24690 -> trailing stop should advance to 24690 - 50 = 24640.
        val atT1Intraday = TrackedSetup(
            id = "nifty-intraday-t1",
            symbol = ChainSetupScope.trackerKey("NIFTY"),
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "BUY intraday breakout",
            trigger = 24_500.0,
            stop = 24_570.0,
            initialStop = 24_400.0,
            target1 = 24_620.0,
            target2 = 24_720.0,
            target3 = 24_820.0,
            status = SetupStatus.AT_T1,
            armedAtMillis = now - 900_000L,
            triggeredAtMillis = now - 600_000L,
            t1AtMillis = now - 120_000L,
            mfe = 1.2
        )

        // AT_T2 SHORT SCALP on BANKNIFTY: entry 52000, initialStop 52200 (1R = 200, 0.5R = 100), T1 51600, T2 51400, T3 51200.
        // Live spot dropped to 51280 -> trailing stop tightens to 51280 + 100 = 51380 (better than T1=51600).
        val atT2ShortScalp = TrackedSetup(
            id = "bn-scalp-t2",
            symbol = ChainSetupScope.trackerKey("BANKNIFTY"),
            tier = SetupTier.SCALP,
            direction = -1,
            label = "SELL chain breakdown",
            trigger = 52_000.0,
            stop = 51_500.0,
            initialStop = 52_200.0,
            target1 = 51_600.0,
            target2 = 51_400.0,
            target3 = 51_200.0,
            status = SetupStatus.AT_T2,
            armedAtMillis = now - 900_000L,
            triggeredAtMillis = now - 600_000L,
            t1AtMillis = now - 300_000L,
            t2AtMillis = now - 60_000L,
            mfe = 3.0
        )

        val quotes = mapOf(
            "NIFTY 50" to Instrument(
                symbol = "NIFTY 50",
                displayName = "NIFTY 50",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("24690.00"),
                previousClose = BigDecimal("24450.00"),
                dayHigh = BigDecimal("24695.00"),
                dayLow = BigDecimal("24400.00"),
                volume = 1_000_000L
            ),
            "NIFTY BANK" to Instrument(
                symbol = "NIFTY BANK",
                displayName = "NIFTY BANK",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("51280.00"),
                previousClose = BigDecimal("52050.00"),
                dayHigh = BigDecimal("52100.00"),
                dayLow = BigDecimal("51270.00"),
                volume = 800_000L
            )
        )

        val items = SetupsViewModel.buildDataDashSignals(
            openChainSetups = listOf(atT1Intraday, atT2ShortScalp),
            scores = emptyList(),
            quotesBySymbol = quotes
        )

        val intradayItem = items.first { it.id.endsWith("nifty-intraday-t1") }
        assertEquals(24_640.0, intradayItem.stopLoss!!, 1e-9)
        assertEquals(24_720.0, intradayItem.target2!!, 1e-9)
        assertEquals(24_820.0, intradayItem.target3!!, 1e-9)

        val scalpItem = items.first { it.id.endsWith("bn-scalp-t2") }
        assertEquals(51_380.0, scalpItem.stopLoss!!, 1e-9)
        assertEquals(51_400.0, scalpItem.target2!!, 1e-9)
        assertEquals(51_200.0, scalpItem.target3!!, 1e-9)
    }

    @Test
    fun buildDataDashSignals_heroZeroMovesStopToCostAtHalfXAndTrailsLivePast1x() {
        val now = ZonedDateTime.of(2026, 12, 10, 14, 50, 0, 0, ist).toInstant().toEpochMilli()

        // Active Hero Zero on NIFTY: entry 24600, SL 24560 (1R = 40, 0.5R = 20), 1x=24640, 3x=24720, 5x=24800.
        val activeHeroZero = TrackedSetup(
            id = "nifty-hz-active",
            symbol = ChainSetupScope.trackerKey("NIFTY"),
            tier = SetupTier.HERO_ZERO,
            direction = 1,
            label = "BUY 24650 CE Hero Zero · Wall Squeeze",
            trigger = 24_600.0,
            stop = 24_560.0,
            initialStop = 24_560.0,
            target1 = 24_640.0,
            target2 = 24_720.0,
            target3 = 24_800.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 600_000L,
            triggeredAtMillis = now - 300_000L
        )

        // At +0.5R (24620 = 50% of 1x) -> SL moves to cost (24600).
        assertEquals(24_600.0, SetupsViewModel.effectiveLiveStop(activeHeroZero, 24_620.0), 1e-9)
        // Once live LTP crosses 1x to 24690 (past 2x) -> SL immediately trails 0.5R behind live LTP = 24670.
        assertEquals(24_670.0, SetupsViewModel.effectiveLiveStop(activeHeroZero, 24_690.0), 1e-9)

        val quotes = mapOf(
            "NIFTY 50" to Instrument(
                symbol = "NIFTY 50",
                displayName = "NIFTY 50",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal("24690.00"),
                previousClose = BigDecimal("24500.00"),
                dayHigh = BigDecimal("24700.00"),
                dayLow = BigDecimal("24480.00"),
                volume = 1_500_000L
            )
        )
        val items = SetupsViewModel.buildDataDashSignals(
            openChainSetups = listOf(activeHeroZero),
            scores = emptyList(),
            quotesBySymbol = quotes
        )
        val hzCard = items.single()
        assertTrue(hzCard.isStopAtCost)
        assertEquals(24_670.0, hzCard.stopLoss!!, 1e-9)
        assertEquals(24_640.0, hzCard.target1!!, 1e-9)
        assertEquals(24_720.0, hzCard.target2!!, 1e-9)
        assertEquals(24_800.0, hzCard.target3!!, 1e-9)
    }

    @Test
    fun effectiveLiveStop_strictlyMonotonicNeverLoosensWhenLtpFluctuates() {
        SetupsViewModel.clearMonotonicStopCache()
        val now = ZonedDateTime.of(2026, 12, 10, 11, 30, 0, 0, ist).toInstant().toEpochMilli()

        val longActive = TrackedSetup(
            id = "mono-long-1",
            symbol = ChainSetupScope.trackerKey("NIFTY"),
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "BUY intraday",
            trigger = 24_500.0,
            stop = 24_400.0,
            initialStop = 24_400.0, // 1R = 100, 0.5R = 50
            target1 = 24_600.0,
            target2 = 24_700.0,
            target3 = 24_800.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 600_000L,
            triggeredAtMillis = now - 300_000L
        )

        // Spikes past T1 to 24680 -> trail SL jumps to 24630.
        assertEquals(24_630.0, SetupsViewModel.effectiveLiveStop(longActive, 24_680.0), 1e-9)
        // LTP drops back to 24610 and even 24540 (below T1) -> trail SL MUST stay locked at 24630.
        assertEquals(24_630.0, SetupsViewModel.effectiveLiveStop(longActive, 24_610.0), 1e-9)
        assertEquals(24_630.0, SetupsViewModel.effectiveLiveStop(longActive, 24_540.0), 1e-9)
        // New high 24720 -> trail SL advances to 24670, and holds on pullback.
        assertEquals(24_670.0, SetupsViewModel.effectiveLiveStop(longActive, 24_720.0), 1e-9)
        assertEquals(24_670.0, SetupsViewModel.effectiveLiveStop(longActive, 24_685.0), 1e-9)

        val shortActive = TrackedSetup(
            id = "mono-short-1",
            symbol = ChainSetupScope.trackerKey("BANKNIFTY"),
            tier = SetupTier.SCALP,
            direction = -1,
            label = "SELL scalp",
            trigger = 52_000.0,
            stop = 52_200.0,
            initialStop = 52_200.0, // 1R = 200, 0.5R = 100
            target1 = 51_800.0,
            target2 = 51_600.0,
            target3 = 51_400.0,
            status = SetupStatus.ACTIVE,
            armedAtMillis = now - 600_000L,
            triggeredAtMillis = now - 300_000L
        )

        // Drops past T1 to 51650 -> trail SL tightens to 51750.
        assertEquals(51_750.0, SetupsViewModel.effectiveLiveStop(shortActive, 51_650.0), 1e-9)
        // Bounces back to 51900 -> trail SL MUST stay locked at 51750.
        assertEquals(51_750.0, SetupsViewModel.effectiveLiveStop(shortActive, 51_900.0), 1e-9)
        // Drops further to 51550 -> trail SL tightens to 51650 and holds on bounce.
        assertEquals(51_650.0, SetupsViewModel.effectiveLiveStop(shortActive, 51_550.0), 1e-9)
        assertEquals(51_650.0, SetupsViewModel.effectiveLiveStop(shortActive, 51_700.0), 1e-9)

        SetupsViewModel.clearMonotonicStopCache()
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
