package com.example.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.example.domain.market.FundamentalScorecard
import com.example.domain.market.FundamentalVerdict
import com.example.domain.market.HeatmapAssetNode
import com.example.domain.market.MaCrossoverSignal
import com.example.domain.market.StockFundamentalProfile
import com.example.domain.market.StockMarketSnapshot
import com.example.ui.screens.heatmaps.HeatmapNodeDetailSheetContent
import com.example.ui.screens.market.FundamentalAnalysisSheetContent
import com.example.ui.theme.PaperPulseTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class HeatmapSheetFooterTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun heatmap_sheet_sticky_action_footer_stays_visible_at_default_height_and_after_scrolling() {
        var openChartClicks = 0
        var tradeNowClicks = 0

        val node = HeatmapAssetNode(
            id = "NSE:RELIANCE",
            symbol = "RELIANCE",
            displaySymbol = "RELIANCE",
            name = "Reliance Industries Limited",
            groupLabel = "Energy & Retail",
            isCrypto = false,
            priceFormatted = "₹2,945.50",
            rawPrice = 2945.50,
            changePercent = 2.45,
            marketCapNormalizedUsd = 240_000_000_000.0,
            volumeNormalizedUsd = 950_000_000.0,
            marketCapLabel = "₹19.9L Cr",
            volumeLabel = "8.4M",
            rsi14 = 61.8,
            maSignal = MaCrossoverSignal.GOLDEN_CROSS
        )

        composeRule.setContent {
            PaperPulseTheme {
                HeatmapNodeDetailSheetContent(
                    node = node,
                    onOpenFundamentals = {},
                    onOpenChart = { openChartClicks++ },
                    onTradeNow = { tradeNowClicks++ },
                    onDismiss = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                )
            }
        }

        // Default height: both sticky footer buttons are visible and tappable
        composeRule.onNodeWithTag("heatmap_action_footer").assertIsDisplayed()
        composeRule.onNodeWithTag("heatmap_open_chart_RELIANCE")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithTag("heatmap_trade_now_RELIANCE")
            .assertIsDisplayed()
            .assertHasClickAction()

        // Scroll body content to the bottom
        composeRule.onNodeWithTag("heatmap_sheet_scroll_body").performTouchInput { swipeUp() }
        composeRule.onNodeWithTag("heatmap_sheet_scroll_body").performTouchInput { swipeUp() }

        // After scrolling content to bottom: both buttons remain visible and tappable
        composeRule.onNodeWithTag("heatmap_open_chart_RELIANCE")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag("heatmap_trade_now_RELIANCE")
            .assertIsDisplayed()
            .performClick()

        assertEquals(1, openChartClicks)
        assertEquals(1, tradeNowClicks)
    }

    @Test
    fun fundamental_sheet_sticky_action_footer_stays_visible_after_scrolling_content() {
        var openChartClicks = 0
        var tradeNowClicks = 0

        val profile = StockFundamentalProfile(
            symbol = "TCS",
            companyName = "Tata Consultancy Services Ltd",
            sector = "IT Services",
            marketCapCr = 1_480_000.0,
            peRatio = 29.4,
            pbRatio = 15.2,
            evEbitda = 21.1,
            roePercent = 48.6,
            rocePercent = 61.2,
            dividendYieldPercent = 1.42,
            debtToEquity = 0.04,
            currentRatio = 2.65,
            operatingMarginPercent = 24.8,
            netProfitMarginPercent = 19.3,
            revenueGrowthYoyPercent = 8.4,
            profitGrowthYoyPercent = 11.2,
            eps = 136.5,
            promoterHoldingPercent = 71.77,
            fiiHoldingPercent = 12.6,
            diiHoldingPercent = 10.8,
            refPrice = 4020.0,
            refPrevClose = 3985.0,
            ref52WeekHigh = 4592.0,
            ref52WeekLow = 3591.0,
            avgVolume20D = 2_350_000L
        )
        val stock = StockMarketSnapshot(
            profile = profile,
            ltp = BigDecimal("4020.00"),
            previousClose = BigDecimal("3985.00"),
            dayHigh = BigDecimal("4044.00"),
            dayLow = BigDecimal("3978.00"),
            volume = 2_410_000L,
            fiftyTwoWeekHigh = BigDecimal("4592.00"),
            fiftyTwoWeekLow = BigDecimal("3591.00"),
            isLiveQuote = true,
            scorecard = FundamentalScorecard(
                valuationScore = 72,
                profitabilityScore = 95,
                growthScore = 76,
                financialHealthScore = 96,
                overallScore = 85,
                verdict = FundamentalVerdict.STRONG_BUY_QUALITY,
                strengths = listOf("High ROE & zero net debt", "Consistent dividend payout"),
                watchouts = listOf("Premium valuation multiple")
            )
        )

        composeRule.setContent {
            PaperPulseTheme {
                FundamentalAnalysisSheetContent(
                    stock = stock,
                    onOpenChart = { openChartClicks++ },
                    onTradeNow = { tradeNowClicks++ },
                    onDismiss = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(440.dp)
                )
            }
        }

        // Default height
        composeRule.onNodeWithTag("fundamental_open_chart_TCS").assertIsDisplayed().assertHasClickAction()
        composeRule.onNodeWithTag("fundamental_trade_now_TCS").assertIsDisplayed().assertHasClickAction()

        // Scroll long fundamental report to bottom
        repeat(4) {
            composeRule.onNodeWithTag("fundamental_sheet_scroll_body").performTouchInput { swipeUp() }
        }

        // Sticky footer remains visible and tappable
        composeRule.onNodeWithTag("fundamental_open_chart_TCS").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("fundamental_trade_now_TCS").assertIsDisplayed().performClick()

        assertEquals(1, openChartClicks)
        assertEquals(1, tradeNowClicks)
    }
}
