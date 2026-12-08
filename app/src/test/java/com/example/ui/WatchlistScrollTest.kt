package com.example.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.ui.screens.watchlist.WatchlistScreenContent
import com.example.ui.screens.watchlist.WatchlistUiState
import com.example.ui.theme.PaperPulseTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WatchlistScrollTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun watchlist_with_25_instruments_scrolls_as_one_vertical_unit_from_first_to_last() {
        val seededInstruments = (1..25).map { idx ->
            val symbol = "SYM%02d".format(idx)
            val ltp = BigDecimal.valueOf(1000L + idx * 15L)
            val prev = BigDecimal.valueOf(990L + idx * 15L)
            Instrument(
                symbol = symbol,
                displayName = "PaperPulse Equity #$idx",
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = ltp,
                previousClose = prev,
                dayHigh = ltp.add(BigDecimal("12.00")),
                dayLow = prev.subtract(BigDecimal("8.00")),
                volume = 250_000L + idx * 10_000L
            )
        }

        val state = WatchlistUiState(instruments = seededInstruments)

        composeRule.setContent {
            PaperPulseTheme {
                WatchlistScreenContent(
                    state = state,
                    onSearchChange = {},
                    onSegmentSelected = {},
                    onTypeSelected = {},
                    onQuickLiveSearch = { _, _ -> },
                    onAddAndOpenLiveInstrument = { _, _, _ -> },
                    onInstrumentClick = {},
                    onSetPriceAlertClick = {},
                    onOpenAlertsManager = {},
                    onSelectNewsSymbol = {},
                    onRefreshWatchlistNews = {},
                    onOpenFundamentals = {},
                    onRefreshGlobalMarkets = {},
                    onReconnectFeed = {},
                    onSwitchToSimulatedFeed = {},
                    onOpenFeedSettings = {},
                    onOpenOptionChain = {},
                    onOpenNews = {},
                    onOpenMarketPulse = {},
                    onOpenStrategyCoaches = {}
                )
            }
        }

        // Verify the single root LazyColumn contains the filter chips and can scroll
        // seamlessly from the first seeded instrument all the way to the 25th instrument.
        composeRule.onNodeWithTag("watchlist_lazy_column").assertIsDisplayed()
        composeRule.onNodeWithTag("watchlist_lazy_column")
            .performScrollToNode(hasTestTag("instrument_card_SYM01"))
        composeRule.onNodeWithTag("instrument_card_SYM01").assertIsDisplayed()

        composeRule.onNodeWithTag("watchlist_lazy_column")
            .performScrollToNode(hasTestTag("instrument_card_SYM25"))
        composeRule.onNodeWithTag("instrument_card_SYM25").assertIsDisplayed()
    }
}
