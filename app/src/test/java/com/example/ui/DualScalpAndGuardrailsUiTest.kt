package com.example.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.ui.components.RiskDisciplineCard
import com.example.ui.screens.chart.DualScalpChartUiState
import com.example.ui.screens.chart.DualScalpExecutionDock
import com.example.ui.theme.PaperPulseTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DualScalpAndGuardrailsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `dual scalp dock fires 1-click CE and PE orders and disables when guardrail locked`() {
        val ceLeg = OptionLegQuote(
            symbol = "NIFTY",
            tradingSymbol = "NIFTY28NOV24500CE",
            exchange = "NFO",
            symbolToken = "1001",
            exchangeTypeCode = 2,
            segment = MarketSegment.NSE,
            lotSize = 75,
            tickSize = BigDecimal("0.05"),
            strikePrice = BigDecimal("24500"),
            optionType = OptionType.CE,
            expiryLabel = "28NOV",
            ltp = BigDecimal("142.50")
        )
        val peLeg = ceLeg.copy(
            tradingSymbol = "NIFTY28NOV24500PE",
            symbolToken = "1002",
            optionType = OptionType.PE,
            ltp = BigDecimal("128.00")
        )
        val clickedSides = mutableListOf<OptionType>()

        composeRule.setContent {
            PaperPulseTheme {
                DualScalpExecutionDock(
                    state = DualScalpChartUiState(
                        ceLeg = ceLeg,
                        peLeg = peLeg,
                        selectedLeg = ceLeg,
                        lots = 1,
                        guardrailStatus = RiskGuardrailStatus(isLocked = false)
                    ),
                    onSelectRiskPreset = {},
                    onDecrementLots = {},
                    onIncrementLots = {},
                    onApplyRiskLots = {},
                    onQuickScalpOrder = { clickedSides += it },
                    onExitOption = {}
                )
            }
        }

        composeRule.onNodeWithTag("dual_scalp_buy_ce_btn").assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.onNodeWithTag("dual_scalp_buy_pe_btn").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(listOf(OptionType.CE, OptionType.PE), clickedSides)
    }

    @Test
    fun `dual scalp dock disables 1-click buttons and shows banner when max-loss lock active`() {
        val ceLeg = OptionLegQuote(
            symbol = "NIFTY",
            tradingSymbol = "NIFTY28NOV24500CE",
            exchange = "NFO",
            symbolToken = "1001",
            exchangeTypeCode = 2,
            segment = MarketSegment.NSE,
            lotSize = 75,
            tickSize = BigDecimal("0.05"),
            strikePrice = BigDecimal("24500"),
            optionType = OptionType.CE,
            expiryLabel = "28NOV",
            ltp = BigDecimal("142.50")
        )
        val peLeg = ceLeg.copy(
            tradingSymbol = "NIFTY28NOV24500PE",
            symbolToken = "1002",
            optionType = OptionType.PE
        )

        composeRule.setContent {
            PaperPulseTheme {
                DualScalpExecutionDock(
                    state = DualScalpChartUiState(
                        ceLeg = ceLeg,
                        peLeg = peLeg,
                        selectedLeg = ceLeg,
                        lots = 1,
                        guardrailStatus = RiskGuardrailStatus(
                            isLocked = true,
                            todayLossUsedPercent = 3.2,
                            reasons = listOf("Daily Max-Loss 3.0% reached")
                        )
                    ),
                    onSelectRiskPreset = {},
                    onDecrementLots = {},
                    onIncrementLots = {},
                    onApplyRiskLots = {},
                    onQuickScalpOrder = {},
                    onExitOption = {}
                )
            }
        }

        composeRule.onNodeWithTag("dual_scalp_guardrail_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("dual_scalp_buy_ce_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("dual_scalp_buy_pe_btn").assertIsNotEnabled()
    }

    @Test
    fun `risk discipline card displays lock status and grants 15m override on tap`() {
        var overrideGranted = false

        composeRule.setContent {
            PaperPulseTheme {
                RiskDisciplineCard(
                    config = RiskGuardrailConfig.DEFAULT,
                    indiaStatus = RiskGuardrailStatus(
                        isLocked = true,
                        cooldownRemainingMinutes = 24,
                        consecutiveLossesToday = 3,
                        reasons = listOf("Cooldown active: 24m remaining after 3 consecutive losses")
                    ),
                    cryptoStatus = RiskGuardrailStatus(),
                    onUpdateConfig = {},
                    onGrantOverride15m = { overrideGranted = true },
                    onClearOverride = {}
                )
            }
        }

        composeRule.onNodeWithTag("risk_discipline_card").assertIsDisplayed()
        composeRule.onNodeWithText("ENTRIES LOCKED").assertIsDisplayed()
        composeRule.onNodeWithTag("guardrail_override_15m_button").performClick()
        assertTrue(overrideGranted)
    }
}
